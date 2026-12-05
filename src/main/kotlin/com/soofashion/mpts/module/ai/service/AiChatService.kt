package com.soofashion.mpts.module.ai.service

import cn.hutool.json.JSONArray
import cn.hutool.json.JSONObject
import cn.hutool.json.JSONUtil
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.databind.ObjectMapper
import com.soofashion.mpts.module.ai.client.WorkbuddyAcpClient
import com.soofashion.mpts.module.ai.client.WorkbuddyCapiClient
import com.soofashion.mpts.module.ai.dao.AiChatMessageMapper
import com.soofashion.mpts.module.ai.dao.AiChatPreferenceMapper
import com.soofashion.mpts.module.ai.entity.AiChatMessageEntity
import com.soofashion.mpts.module.ai.entity.AiChatPreferenceEntity
import com.soofashion.mpts.module.system.service.SysConfigService
import com.soofashion.mpts.module.user.security.CustomUserDetails
import jakarta.annotation.PreDestroy
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Service
import java.io.PrintWriter
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AI 聊天编排：腾讯云 WorkBuddy Managed Agents（控制面建会话 + ACP 数据面对话）→ 流式返回，同时持久化消息。
 *
 * SSE 协议：
 * - 默认 data:<JSON 字符串>            正文增量
 * - event:reasoning data:<JSON 字符串> 思考过程增量
 * - event:search    data:<JSON 对象>   联网搜索过程（search / source / done）
 * - event:tool      data:<JSON 对象>   工具调用及其状态
 * - event:artifact  data:<JSON 对象>   会话产物（event=created/updated/deleted + artifact）
 * - event:status    data:<JSON 字符串> 阶段提示（规划 / 处理中）
 * - event:meta      data:<JSON 对象>   消息落库 id
 * - event:error     data:<JSON 字符串> 错误信息
 * - event:done      data:<JSON 对象>   结束（含 status: done/stopped/error）
 */
@Service
class AiChatService(
    private val workbuddyCapiClient: WorkbuddyCapiClient,
    private val workbuddyAcpClient: WorkbuddyAcpClient,
    private val aiContextService: AiContextService,
    private val aiAttachmentService: AiAttachmentService,
    private val aiChatMessageMapper: AiChatMessageMapper,
    private val aiChatPreferenceMapper: AiChatPreferenceMapper,
    private val sysConfigService: SysConfigService,
    private val objectMapper: ObjectMapper
) {

    private val log = LoggerFactory.getLogger(javaClass)

    data class PreferenceDTO(val thinking: Boolean, val webSearch: Boolean)

    data class ChatMessageDTO(
        val role: String,
        val content: String = "",
        val attachments: List<AiAttachmentService.AttachmentDTO>? = null
    )

    data class SearchEvent(
        /** search / source / done / unavailable（start/query 为旧数据兼容） */
        val type: String,
        val query: String? = null,
        val title: String? = null,
        val url: String? = null
    )

    data class ToolStep(
        val id: String,
        /** 工具显示名（含 MCP 工具名） */
        val name: String? = null,
        /** read / edit / execute / search / fetch / other */
        val kind: String? = null,
        /** pending / in_progress / completed / failed */
        val status: String? = null,
        val title: String? = null,
        /** search 类工具提取到的查询词 */
        val query: String? = null
    )

    data class ArtifactInfo(
        /** agent:///artifacts/xxx，产物唯一标识 */
        val uri: String,
        /** media / plan / tasks / overview */
        val type: String? = null,
        val name: String? = null,
        val title: String? = null,
        val description: String? = null,
        val mimeType: String? = null,
        val size: Long? = null,
        val createdAt: String? = null,
        /** 所属助手消息 id，会话产物面板用于定位 */
        val messageId: Long? = null
    )

    data class HistoryItem(
        val id: Long?,
        val role: String,
        val content: String,
        val reasoning: String?,
        val searchSteps: List<SearchEvent>,
        val toolSteps: List<ToolStep>,
        val artifacts: List<ArtifactInfo>,
        val attachments: List<AiAttachmentService.AttachmentDTO>,
        val status: String,
        val createTime: String?
    )

    private data class AgentSessionState(
        val sessionId: String,
        val endpointUrl: String,
        val agentId: String,
        val versionId: String? = null,
        val contextDate: String? = null
    )

    private data class SessionHandle(val state: AgentSessionState, val isNew: Boolean)

    private val sessionLocks = ConcurrentHashMap<Long, Any>()

    /** SSE 保活线程：全程定时回注释帧，防止代理/浏览器在等待上游时把空闲连接掐断 */
    private val heartbeatScheduler: ScheduledExecutorService =
        Executors.newScheduledThreadPool(1) { runnable ->
            Thread(runnable, "ai-sse-heartbeat").apply { isDaemon = true }
        }

    private data class RecentRequest(
        val userId: Long,
        val userMessageId: Long?,
        val assistantMessageId: Long?,
        val createdAt: Long
    )

    /** requestId → 首次尝试落库的消息 id，自动重连复用时覆盖旧记录，避免历史出现重复提问 */
    private val recentRequests = ConcurrentHashMap<String, RecentRequest>()

    @PreDestroy
    fun shutdownHeartbeat() {
        heartbeatScheduler.shutdownNow()
    }

    private fun pruneRecentRequests() {
        if (recentRequests.size <= MAX_RECENT_REQUESTS) return
        val cutoff = System.currentTimeMillis() - RECENT_REQUEST_TTL_MS
        recentRequests.forEach { (key, value) ->
            if (value.createdAt < cutoff) recentRequests.remove(key, value)
        }
    }

    /**
     * 流式聊天：写 SSE 响应，同时保存用户消息与助手回复。
     *
     * requestId 由前端每次发送生成，自动重连时复用，用于覆盖上一轮断连残留的消息。
     */
    fun streamChat(
        messages: List<ChatMessageDTO>,
        thinking: Boolean,
        webSearch: Boolean,
        replaceFromId: Long?,
        requestId: String?,
        response: HttpServletResponse
    ) {
        response.contentType = "text/event-stream;charset=UTF-8"
        response.setHeader("Cache-Control", "no-cache")
        response.setHeader("Connection", "keep-alive")
        response.setHeader("X-Accel-Buffering", "no")

        val sse = Sse(response.writer)
        // 建连立刻回一帧并开始保活，避免初始化/加载会话期间没有数据被判定为超时
        sse.ping()
        val heartbeat = heartbeatScheduler.scheduleAtFixedRate(
            { sse.ping() },
            HEARTBEAT_INTERVAL_MS,
            HEARTBEAT_INTERVAL_MS,
            TimeUnit.MILLISECONDS
        )
        try {
            streamChatInternal(messages, thinking, webSearch, replaceFromId, requestId, sse)
        } finally {
            heartbeat.cancel(false)
        }
    }

    private fun streamChatInternal(
        messages: List<ChatMessageDTO>,
        thinking: Boolean,
        webSearch: Boolean,
        replaceFromId: Long?,
        requestId: String?,
        sse: Sse
    ) {
        val userId = currentUserId()

        val sanitized = messages
            .filter { it.role == "user" || it.role == "assistant" }
            .takeLast(MAX_HISTORY)
        val lastUserIndex = sanitized.indexOfLast { it.role == "user" }
        if (lastUserIndex < 0) {
            sse.send("error", json("消息列表不能为空"))
            sse.send("done", doneJson(null, "error"))
            return
        }
        val lastUser = sanitized[lastUserIndex]
        if (lastUser.content.isBlank() && lastUser.attachments.isNullOrEmpty()) {
            sse.send("error", json("消息内容不能为空"))
            sse.send("done", doneJson(null, "error"))
            return
        }

        // 编辑重发：软删除被编辑消息及其之后的所有消息，并重建 Agent 会话以丢弃旧分支上下文
        if (replaceFromId != null && replaceFromId > 0) {
            aiChatMessageMapper.update(
                null,
                UpdateWrapper<AiChatMessageEntity>()
                    .eq("user_id", userId)
                    .eq("deleted", 0)
                    .ge("id", replaceFromId)
                    .set("deleted", 1)
            )
            clearAgentSession(userId)
        }

        // 自动重连复用同一个 requestId：先软删除上一轮残留消息，历史里只保留最后一次提问
        val requestKey = requestId?.trim()?.takeIf { it.isNotBlank() }?.let { "$userId:$it" }
        if (requestKey != null) {
            recentRequests[requestKey]?.let { previous ->
                val ids = listOfNotNull(previous.userMessageId, previous.assistantMessageId)
                if (previous.userId == userId && ids.isNotEmpty()) {
                    aiChatMessageMapper.update(
                        null,
                        UpdateWrapper<AiChatMessageEntity>()
                            .eq("user_id", userId)
                            .`in`("id", ids)
                            .set("deleted", 1)
                    )
                }
            }
        }

        val userEntity = AiChatMessageEntity(
            userId = userId,
            role = "user",
            content = lastUser.content,
            attachments = serializeAttachments(lastUser.attachments),
            status = "done"
        )
        aiChatMessageMapper.insert(userEntity)

        val assistantEntity = AiChatMessageEntity(
            userId = userId,
            role = "assistant",
            content = "",
            status = "streaming"
        )
        aiChatMessageMapper.insert(assistantEntity)

        if (requestKey != null) {
            recentRequests[requestKey] = RecentRequest(
                userId = userId,
                userMessageId = userEntity.id,
                assistantMessageId = assistantEntity.id,
                createdAt = System.currentTimeMillis()
            )
            pruneRecentRequests()
        }

        sse.send(
            "meta",
            json(
                mapOf(
                    "userMessageId" to userEntity.id,
                    "assistantMessageId" to assistantEntity.id
                )
            )
        )

        val content = StringBuilder()
        val reasoning = StringBuilder()
        val searchSteps = mutableListOf<SearchEvent>()
        val toolSteps = LinkedHashMap<String, ToolStep>()
        val artifacts = LinkedHashMap<String, ArtifactInfo>()
        var errorMsg: String? = null

        try {
            val credentials = workbuddyCapiClient.credentials()
            workbuddyCapiClient.validate(credentials)

            var attempt = 0
            while (true) {
                val handle = ensureAgentSession(userId, credentials)
                val collecting = AtomicBoolean(true)
                try {
                    val token = workbuddyCapiClient.accessToken(credentials)
                    val blocks = buildPromptBlocks(
                        lastUser = lastUser,
                        priorMessages = sanitized.take(lastUserIndex),
                        isNewSession = handle.isNew,
                        thinking = thinking,
                        webSearch = webSearch
                    )
                    val result = workbuddyAcpClient.prompt(
                        endpointUrl = handle.state.endpointUrl,
                        sessionId = handle.state.sessionId,
                        token = token,
                        blocks = blocks,
                        timeoutMs = PROMPT_TIMEOUT_MS,
                        callbacks = WorkbuddyAcpClient.Callbacks(
                            onContent = { tokenText ->
                                if (collecting.get() && tokenText.isNotEmpty()) {
                                    content.append(tokenText)
                                    sse.send(null, json(tokenText))
                                }
                            },
                            // 思考过程始终下发，前端按需折叠展示
                            onReasoning = { thought ->
                                if (collecting.get() && thought.isNotEmpty()) {
                                    reasoning.append(thought)
                                    sse.send("reasoning", json(thought))
                                }
                            },
                            onTool = { tool ->
                                if (collecting.get()) {
                                    val process = mergeToolStep(tool, toolSteps)
                                    sse.send("tool", json(process.step))
                                    process.search?.let { event ->
                                        if (appendSearchStep(searchSteps, event)) sse.send("search", json(event))
                                    }
                                    process.sources.forEach { event ->
                                        if (appendSearchStep(searchSteps, event)) sse.send("search", json(event))
                                    }
                                    if (process.searchFinished) {
                                        val done = SearchEvent("done")
                                        if (appendSearchStep(searchSteps, done)) sse.send("search", json(done))
                                    }
                                }
                            },
                            onArtifact = { update ->
                                if (collecting.get()) {
                                    applyArtifact(update, artifacts)?.let { (event, artifact) ->
                                        sse.send(
                                            "artifact",
                                            json(mapOf("event" to event, "artifact" to artifact))
                                        )
                                    }
                                }
                            },
                            onStatus = { status -> if (collecting.get()) sse.send("status", json(status)) },
                            shouldAbort = { sse.closed },
                            onKeepAlive = { sse.ping() }
                        )
                    )
                    collecting.set(false)

                    // 上下文真正送达后才记为已注入，拒绝/失败时下轮重新注入
                    if (handle.isNew && result.stopReason != "refusal") {
                        saveAgentSession(userId, handle.state.copy(contextDate = LocalDate.now().toString()))
                    }

                    when (result.stopReason) {
                        "cancelled" -> {
                            if (sse.closed) {
                                // 用户主动停止，保留已生成内容
                            } else {
                                errorMsg = result.errorMessage ?: "本轮对话等待超时"
                            }
                        }

                        "refusal" -> errorMsg = result.errorMessage ?: "本轮对话被拒绝（额度或模型不可用）"
                    }
                    break
                } catch (e: Exception) {
                    collecting.set(false)
                    val retryable = attempt == 0 && content.isEmpty() && reasoning.isEmpty()
                    if (retryable && isAuthFailure(e)) {
                        log.warn("WorkBuddy 鉴权失败，刷新凭证后重试: {}", e.message)
                        workbuddyCapiClient.clearTokenCache()
                        attempt++
                        continue
                    }
                    if (retryable && isSessionFailure(e)) {
                        log.warn("WorkBuddy 会话不可用，重建会话后重试: {}", e.message)
                        clearAgentSession(userId)
                        attempt++
                        continue
                    }
                    throw e
                }
            }
        } catch (e: Exception) {
            log.warn("AI 聊天调用异常", e)
            errorMsg = e.message ?: "AI 服务调用失败"
        }

        if (errorMsg != null) {
            sse.send("error", json(errorMsg!!))
        }

        val stopped = sse.closed
        val status = when {
            stopped -> "stopped"
            errorMsg != null -> "error"
            else -> "done"
        }
        val finalContent = content.toString().ifBlank {
            if (status == "error") "⚠️ ${errorMsg.orEmpty()}" else ""
        }

        try {
            assistantEntity.content = finalContent
            assistantEntity.reasoning = reasoning.toString().ifBlank { null }
            assistantEntity.searchInfo =
                serializeProcess(searchSteps, toolSteps.values.toList(), artifacts.values.toList())
            assistantEntity.status = status
            if (status == "stopped" && finalContent.isBlank() && reasoning.isBlank()) {
                // 用户打断且没有任何内容时不保留空气泡
                assistantEntity.deleted = 1
            }
            aiChatMessageMapper.updateById(assistantEntity)
        } catch (e: Exception) {
            log.warn("保存 AI 回复失败", e)
        }

        sse.send("done", doneJson(assistantEntity.id, status))
    }

    /**
     * 历史消息（仅当前用户、未软删除），按时间正序。
     */
    fun history(userId: Long): List<HistoryItem> {
        val rows = aiChatMessageMapper.selectList(
            QueryWrapper<AiChatMessageEntity>()
                .eq("user_id", userId)
                .eq("deleted", 0)
                .orderByDesc("id")
                .last("LIMIT $HISTORY_LIMIT")
        ).asReversed()

        return rows.map { row ->
            val process = parseProcessInfo(row.searchInfo)
            HistoryItem(
                id = row.id,
                role = row.role,
                content = row.content.orEmpty(),
                reasoning = row.reasoning,
                searchSteps = process.search,
                toolSteps = process.tools,
                artifacts = process.artifacts.map { it.copy(messageId = row.id) },
                attachments = parseAttachments(row.attachments),
                status = row.status,
                createTime = row.createTime?.format(TIME_FORMAT)
            )
        }
    }

    /**
     * 本次会话的全部产物：本地持久化记录 + 沙箱物料列表，后者能补齐未登记为产物的脚本输出文件。
     */
    fun sessionArtifacts(userId: Long): List<ArtifactInfo> {
        val merged = LinkedHashMap<String, ArtifactInfo>()
        loadArtifactRows(userId).forEach { row ->
            parseProcessInfo(row.searchInfo).artifacts.forEach { artifact ->
                merged[artifact.uri] = artifact.copy(messageId = row.id)
            }
        }
        sandboxArtifacts(userId).forEach { artifact ->
            val stored = merged[artifact.uri]
            merged[artifact.uri] = stored?.copy(size = artifact.size ?: stored.size) ?: artifact
        }
        return merged.values.sortedWith(
            compareByDescending<ArtifactInfo> { it.createdAt ?: "" }.thenBy { it.name ?: it.uri }
        )
    }

    /**
     * 下载产物：WorkBuddy 控制面按物料 ID 签发限时下载链接，服务端代取文件流，浏览器不接触云 API 凭证。
     */
    fun downloadArtifact(userId: Long, uri: String, response: HttpServletResponse) {
        val cleanUri = uri.trim()
        if (!cleanUri.startsWith(ARTIFACT_URI_PREFIX)) {
            throw IllegalArgumentException("无效的产物地址")
        }
        val state = loadAgentSession(userId)
            ?: throw IllegalStateException("当前没有可用的 AI 会话，请重新生成该产物后再下载")
        val path = artifactFsPath(cleanUri)
        val stored = findStoredArtifact(userId, cleanUri)
        val credentials = workbuddyCapiClient.credentials()
        workbuddyCapiClient.validate(credentials)

        val name = artifactFileName(stored, null, cleanUri)
        val artifact = matchSandboxArtifact(credentials, state.sessionId, path)
            ?: throw IllegalStateException("该产物（$name）已不在沙箱内或已超过保留期，请让 AI 重新生成")
        if (!artifact.status.equals("READY", ignoreCase = true)) {
            throw IllegalStateException("该产物（$name）尚未上传完成，请稍后重试")
        }
        val content = workbuddyCapiClient.downloadArtifact(credentials, artifact)

        response.contentType = content.contentType ?: stored?.mimeType ?: "application/octet-stream"
        response.setHeader("Content-Disposition", contentDisposition(artifactFileName(stored, content.fileName, cleanUri)))
        response.setHeader("Cache-Control", "no-store")
        response.outputStream.use { it.write(content.bytes) }
    }

    /** 沙箱物料列表：失败只影响补齐，不影响本地已记录的产物 */
    private fun sandboxArtifacts(userId: Long): List<ArtifactInfo> {
        val state = loadAgentSession(userId) ?: return emptyList()
        val credentials = runCatching { workbuddyCapiClient.credentials() }.getOrNull() ?: return emptyList()
        val artifacts = runCatching { workbuddyCapiClient.listArtifacts(credentials, state.sessionId) }
            .onFailure { log.warn("拉取会话物料列表失败 sessionId={} err={}", state.sessionId, it.message) }
            .getOrNull() ?: return emptyList()
        return artifacts.map { artifact ->
            ArtifactInfo(
                uri = ARTIFACT_URI_PREFIX + artifact.filePath.trimStart('/'),
                type = "media",
                name = artifact.fileName.ifBlank { artifact.filePath.substringAfterLast('/') },
                mimeType = guessMimeType(artifact.fileName),
                size = artifact.size
            )
        }
    }

    /** 先按沙箱绝对路径匹配，路径对不上时退回文件名 */
    private fun matchSandboxArtifact(
        credentials: WorkbuddyCapiClient.Credentials,
        sessionId: String,
        path: String
    ): WorkbuddyCapiClient.Artifact? {
        val artifacts = workbuddyCapiClient.listArtifacts(credentials, sessionId)
        return artifacts.firstOrNull { it.filePath == path }
            ?: artifacts.firstOrNull { it.fileName.isNotBlank() && it.fileName == path.substringAfterLast('/') }
    }

    private fun guessMimeType(fileName: String): String? = when (fileName.substringAfterLast('.', "").lowercase()) {
        "csv" -> "text/csv; charset=UTF-8"
        "txt" -> "text/plain; charset=UTF-8"
        "md" -> "text/markdown; charset=UTF-8"
        "json" -> "application/json; charset=UTF-8"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "xls" -> "application/vnd.ms-excel"
        "zip" -> "application/zip"
        "pdf" -> "application/pdf"
        else -> null
    }

    /**
     * 清空聊天记录：软删除（不物理删除），同时放弃当前 Agent 会话（旧上下文不再使用）。
     */
    fun clearHistory(userId: Long) {
        aiChatMessageMapper.update(
            null,
            UpdateWrapper<AiChatMessageEntity>()
                .eq("user_id", userId)
                .eq("deleted", 0)
                .set("deleted", 1)
        )
        clearAgentSession(userId)
    }

    /**
     * 读取用户开关偏好（默认全开）。
     */
    fun preferences(userId: Long): PreferenceDTO {
        val row = aiChatPreferenceMapper.selectById(userId)
        return PreferenceDTO(thinking = row?.thinking != 0, webSearch = row?.webSearch != 0)
    }

    /**
     * 保存用户开关偏好。
     */
    fun savePreferences(userId: Long, thinking: Boolean, webSearch: Boolean) {
        val row = AiChatPreferenceEntity(
            userId = userId,
            thinking = if (thinking) 1 else 0,
            webSearch = if (webSearch) 1 else 0
        )
        if (aiChatPreferenceMapper.selectById(userId) == null) {
            aiChatPreferenceMapper.insert(row)
        } else {
            aiChatPreferenceMapper.updateById(row)
        }
    }

    // ====================== Agent 会话管理 ======================

    /**
     * 配置保存后清空所有用户的 Agent 会话缓存，使连接器绑定、提示词等改动对新会话生效。
     */
    fun resetAgentSessions() {
        runCatching { sysConfigService.clearByPrefix(SESSION_KEY_PREFIX) }
            .onFailure { log.warn("重置 Agent 会话失败: {}", it.message) }
    }

    /**
     * 复用当前用户的 Agent 会话；不存在或 Agent 配置变更时新建。
     * CreateAgentSession 会拉起真实沙箱并计费，必须避免重复创建。
     */
    private fun ensureAgentSession(
        userId: Long,
        credentials: WorkbuddyCapiClient.Credentials
    ): SessionHandle {
        synchronized(sessionLocks.computeIfAbsent(userId) { Any() }) {
            val existing = loadAgentSession(userId)
            if (
                existing != null &&
                existing.agentId == credentials.agentId &&
                existing.versionId == credentials.versionId &&
                existing.sessionId.isNotBlank() &&
                existing.endpointUrl.isNotBlank()
            ) {
                // contextDate 为空说明完整上下文还没成功送达（新建后失败/重试），本轮仍需注入
                return SessionHandle(existing, isNew = existing.contextDate.isNullOrBlank())
            }

            val created = workbuddyCapiClient.createSession(credentials)
            val state = AgentSessionState(
                sessionId = created.sessionId,
                endpointUrl = created.endpointUrl,
                agentId = credentials.agentId,
                versionId = credentials.versionId,
                contextDate = null
            )
            saveAgentSession(userId, state)
            return SessionHandle(state, isNew = true)
        }
    }

    private fun sessionConfigKey(userId: Long) = "$SESSION_KEY_PREFIX$userId"

    private fun loadAgentSession(userId: Long): AgentSessionState? {
        val raw = sysConfigService.getValue(sessionConfigKey(userId))
        if (raw.isBlank()) return null
        return runCatching {
            val obj = JSONUtil.parseObj(raw)
            val sessionId = obj.getStr("sessionId") ?: return null
            AgentSessionState(
                sessionId = sessionId,
                endpointUrl = obj.getStr("endpointUrl").orEmpty(),
                agentId = obj.getStr("agentId").orEmpty(),
                versionId = obj.getStr("versionId")?.takeIf { it.isNotBlank() },
                contextDate = obj.getStr("contextDate")
            )
        }.getOrNull()
    }

    private fun saveAgentSession(userId: Long, state: AgentSessionState) {
        val value = JSONObject()
            .set("sessionId", state.sessionId)
            .set("endpointUrl", state.endpointUrl)
            .set("agentId", state.agentId)
            .set("versionId", state.versionId)
            .set("contextDate", state.contextDate)
            .toString()
        runCatching { sysConfigService.upsertValues(listOf(sessionConfigKey(userId) to value)) }
            .onFailure { log.warn("保存 Agent 会话失败: {}", it.message) }
    }

    private fun clearAgentSession(userId: Long) {
        runCatching { sysConfigService.upsertValues(listOf(sessionConfigKey(userId) to "")) }
            .onFailure { log.warn("清理 Agent 会话失败: {}", it.message) }
    }

    private fun isAuthFailure(e: Throwable): Boolean = when (e) {
        is WorkbuddyAcpClient.AcpHttpException -> e.status == 401
        is WorkbuddyCapiClient.WorkbuddyApiException ->
            e.code.contains("AuthFailure", ignoreCase = true) || e.code.contains("Unauthorized", ignoreCase = true)
        else -> false
    }

    private fun isSessionFailure(e: Throwable): Boolean {
        val http = e as? WorkbuddyAcpClient.AcpHttpException ?: return false
        if (http.status != 400 && http.status != 403 && http.status != 502) return false
        val body = http.body.lowercase()
        return body.contains("session") || body.contains("runtime role") || body.contains("resolve backend endpoint")
    }

    // ====================== 提示词组装 ======================

    /**
     * 首轮会话注入完整规则、知识库与历史记录；后续轮次只补当天日期和与提问相关的实时数据。
     */
    private fun buildPromptBlocks(
        lastUser: ChatMessageDTO,
        priorMessages: List<ChatMessageDTO>,
        isNewSession: Boolean,
        thinking: Boolean,
        webSearch: Boolean
    ): List<JSONObject> {
        val resolved = if (lastUser.attachments.isNullOrEmpty()) {
            AiAttachmentService.ResolvedContent()
        } else {
            aiAttachmentService.resolve(lastUser.attachments)
        }

        val question = buildString {
            append(lastUser.content.trim())
            if (resolved.textAddon.isNotBlank()) {
                if (isNotEmpty()) appendLine().appendLine()
                append(resolved.textAddon.trim())
            }
            if (isEmpty()) append("请分析附件内容。")
        }

        val text = buildString {
            if (isNewSession) {
                append(aiContextService.buildSystemPrompt(lastUser.content))
                appendLine()
                val history = buildHistoryText(priorMessages)
                if (history.isNotBlank()) {
                    appendLine("## 此前的对话记录")
                    appendLine(history)
                    appendLine()
                }
            } else {
                appendLine("今天是 ${LocalDate.now().format(DATE_FORMAT)}。")
                val dynamic = runCatching { aiContextService.buildDynamicContext(lastUser.content) }
                    .getOrDefault("")
                if (dynamic.isNotBlank()) {
                    appendLine(dynamic)
                    appendLine()
                }
            }
            appendLine("## 用户当前问题")
            append(question)
            appendLine().appendLine()
            append("（如果本轮生成了文件，请登记为会话产物（artifact），并在回复中写明产物名称，方便用户直接下载。）")
            if (thinking) {
                appendLine().appendLine()
                append("（请先进行深入思考：梳理数据口径与计算步骤，再给出结论。）")
            }
            if (webSearch) {
                appendLine().appendLine()
                append("（请使用联网搜索核实最新公开信息后再回答。）")
            }
        }

        val blocks = mutableListOf(JSONObject().set("type", "text").set("text", text))
        resolved.images.take(MAX_IMAGES_FOR_AGENT).forEach { dataUrl ->
            val mime = dataUrl.substringAfter("data:", "image/jpeg").substringBefore(";")
            val base64 = dataUrl.substringAfter("base64,", "")
            if (base64.isNotBlank()) {
                blocks.add(
                    JSONObject()
                        .set("type", "image")
                        .set("data", base64)
                        .set("mimeType", mime.ifBlank { "image/jpeg" })
                )
            }
        }
        return blocks
    }

    private fun buildHistoryText(priorMessages: List<ChatMessageDTO>): String {
        val lines = priorMessages
            .takeLast(MAX_CONTEXT_MESSAGES)
            .mapNotNull { message ->
                val body = message.content.trim()
                if (body.isBlank()) return@mapNotNull null
                if (message.role == "user") "用户：$body" else "助手：$body"
            }
        if (lines.isEmpty()) return ""
        val text = lines.joinToString("\n\n")
        return if (text.length > MAX_HISTORY_CHARS) text.takeLast(MAX_HISTORY_CHARS) else text
    }

    // ====================== 内部方法 ======================

    private fun serializeAttachments(attachments: List<AiAttachmentService.AttachmentDTO>?): String? {
        if (attachments.isNullOrEmpty()) return null
        return runCatching { objectMapper.writeValueAsString(attachments) }.getOrNull()
    }

    private fun parseAttachments(raw: String?): List<AiAttachmentService.AttachmentDTO> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            objectMapper.readValue(raw, object : TypeReference<List<AiAttachmentService.AttachmentDTO>>() {})
        }.getOrDefault(emptyList())
    }

    // ====================== 过程事件（搜索 / 工具） ======================

    private data class ToolProcess(
        val step: ToolStep,
        /** 搜索类工具提取到的查询词 */
        val search: SearchEvent? = null,
        val sources: List<SearchEvent> = emptyList(),
        /** 搜索类工具本轮刚结束 */
        val searchFinished: Boolean = false
    )

    /**
     * tool_call / tool_call_update 按 id 合并：更新只带增量字段，缺失项沿用上一次。
     * 搜索类工具额外提取查询词和结果来源，供前端展示联网搜索过程。
     */
    private fun mergeToolStep(
        tool: WorkbuddyAcpClient.ToolUpdate,
        toolSteps: MutableMap<String, ToolStep>
    ): ToolProcess {
        val previous = toolSteps[tool.id]
        val name = tool.name?.takeIf { it.isNotBlank() } ?: previous?.name ?: "工具"
        val kind = tool.kind?.takeIf { it.isNotBlank() } ?: previous?.kind
        val status = tool.status?.takeIf { it.isNotBlank() } ?: previous?.status
        val title = tool.title?.takeIf { it.isNotBlank() } ?: previous?.title
        val query = previous?.query ?: extractQuery(tool.rawInput) ?: extractQueryFromTitle(title)
        val step = ToolStep(tool.id, name, kind, status, title, query)
        toolSteps[tool.id] = step

        val isSearch = kind == "search" ||
            name.contains("search", ignoreCase = true) ||
            (title?.contains("搜索") == true)
        if (!isSearch) return ToolProcess(step)

        val finished = (status == "completed" || status == "failed") &&
            !(previous?.status == "completed" || previous?.status == "failed")
        return ToolProcess(
            step = step,
            search = query?.let { SearchEvent(type = "search", query = it) },
            sources = extractSources(tool.rawOutput),
            searchFinished = finished
        )
    }

    /** 搜索过程去重：同一查询 / 同一来源 / done 只保留一次 */
    private fun appendSearchStep(list: MutableList<SearchEvent>, event: SearchEvent): Boolean {
        if (list.size >= MAX_SEARCH_STEPS) return false
        val duplicate = when (event.type) {
            "done" -> list.any { it.type == "done" }
            "source" -> list.any { it.type == "source" && it.url == event.url }
            else -> list.any { it.type == "search" && it.query == event.query }
        }
        if (duplicate) return false
        list.add(event)
        return true
    }

    private fun extractQuery(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val parsed = runCatching { JSONUtil.parse(text) }.getOrNull()
        parsed?.let { value -> findFirstString(value, QUERY_KEYS)?.let { return it.take(200) } }
        if (parsed is JSONObject || parsed is JSONArray) return null
        return text.take(200)
    }

    /** 部分 Agent 只在 title 里给出 “Search: xxx”，没有 rawInput */
    private fun extractQueryFromTitle(title: String?): String? {
        val text = title?.trim().orEmpty()
        if (text.isEmpty()) return null
        return TITLE_QUERY.find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }?.take(200)
    }

    private fun findFirstString(value: Any?, keys: List<String>): String? = when (value) {
        is JSONObject ->
            keys.firstNotNullOfOrNull { key -> value.getStr(key)?.trim()?.takeIf { it.isNotBlank() } }
                ?: value.values.firstNotNullOfOrNull { nested -> findFirstString(nested, keys) }

        is JSONArray -> value.firstNotNullOfOrNull { nested -> findFirstString(nested, keys) }
        else -> null
    }

    /** 搜索结果来源：优先解析结构化 url/title，解析不出时回退到文本里的链接 */
    private fun extractSources(raw: String?): List<SearchEvent> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyList()
        val sources = mutableListOf<SearchEvent>()
        val seen = mutableSetOf<String>()

        fun collect(url: String?, title: String?) {
            val clean = url?.trim().orEmpty()
            if (!clean.startsWith("http://") && !clean.startsWith("https://")) return
            if (!seen.add(clean)) return
            sources.add(
                SearchEvent(
                    type = "source",
                    title = title?.trim()?.take(120)?.takeIf { it.isNotBlank() },
                    url = clean.take(500)
                )
            )
        }

        fun walk(value: Any?) {
            when (value) {
                is JSONObject -> {
                    val url = URL_KEYS.firstNotNullOfOrNull { key ->
                        value.getStr(key)?.takeIf { it.isNotBlank() }
                    }
                    if (url != null) {
                        val title = TITLE_KEYS.firstNotNullOfOrNull { key ->
                            value.getStr(key)?.takeIf { it.isNotBlank() }
                        }
                        collect(url, title)
                    }
                    value.values.forEach { walk(it) }
                }

                is JSONArray -> value.forEach { walk(it) }
            }
        }

        runCatching { JSONUtil.parse(text) }.getOrNull()?.let { walk(it) }
        if (sources.isEmpty()) {
            MD_LINK.findAll(text).forEach { match -> collect(match.groupValues[2], match.groupValues[1]) }
            BARE_URL.findAll(text).forEach { match -> collect(match.value, null) }
        }
        return sources.take(MAX_SEARCH_SOURCES)
    }

    private fun serializeProcess(
        search: List<SearchEvent>,
        tools: List<ToolStep>,
        artifacts: List<ArtifactInfo>
    ): String? {
        if (search.isEmpty() && tools.isEmpty() && artifacts.isEmpty()) return null
        val searchArray = JSONArray()
        search.forEach { step ->
            searchArray.add(
                JSONObject()
                    .set("type", step.type)
                    .set("query", step.query)
                    .set("title", step.title)
                    .set("url", step.url)
            )
        }
        val toolArray = JSONArray()
        tools.forEach { step ->
            toolArray.add(
                JSONObject()
                    .set("id", step.id)
                    .set("name", step.name)
                    .set("kind", step.kind)
                    .set("status", step.status)
                    .set("title", step.title)
                    .set("query", step.query)
            )
        }
        val artifactArray = JSONArray()
        artifacts.forEach { artifact ->
            artifactArray.add(
                JSONObject()
                    .set("uri", artifact.uri)
                    .set("type", artifact.type)
                    .set("name", artifact.name)
                    .set("title", artifact.title)
                    .set("description", artifact.description)
                    .set("mimeType", artifact.mimeType)
                    .set("size", artifact.size)
                    .set("createdAt", artifact.createdAt)
            )
        }
        return JSONObject()
            .set("search", searchArray)
            .set("tools", toolArray)
            .set("artifacts", artifactArray)
            .toString()
    }

    // ====================== 会话产物 ======================

    private fun applyArtifact(
        update: WorkbuddyAcpClient.ArtifactUpdate,
        artifacts: MutableMap<String, ArtifactInfo>
    ): Pair<String, ArtifactInfo>? {
        val uri = update.uri.trim()
        if (uri.isEmpty()) return null
        if (update.event == "deleted") {
            val removed = artifacts.remove(uri) ?: return null
            return "deleted" to removed
        }
        val previous = artifacts[uri]
        val event = if (update.event == "updated") "updated" else "created"
        val artifact = ArtifactInfo(
            uri = uri,
            type = update.type ?: previous?.type,
            name = update.name ?: previous?.name,
            title = update.title ?: previous?.title,
            description = update.description ?: previous?.description,
            mimeType = update.mimeType ?: previous?.mimeType,
            size = update.size ?: previous?.size,
            createdAt = previous?.createdAt ?: LocalDateTime.now().format(TIME_FORMAT)
        )
        artifacts[uri] = artifact
        return event to artifact
    }

    private fun toArtifactInfo(obj: JSONObject): ArtifactInfo? {
        val uri = obj.getStr("uri")?.trim().orEmpty()
        if (!uri.startsWith(ARTIFACT_URI_PREFIX)) return null
        return ArtifactInfo(
            uri = uri,
            type = obj.getStr("type"),
            name = obj.getStr("name"),
            title = obj.getStr("title"),
            description = obj.getStr("description"),
            mimeType = obj.getStr("mimeType"),
            size = (obj.get("size") as? Number)?.toLong(),
            createdAt = obj.getStr("createdAt") ?: obj.getStr("updatedAt"),
            messageId = null
        )
    }

    private fun loadArtifactRows(userId: Long): List<AiChatMessageEntity> =
        aiChatMessageMapper.selectList(
            QueryWrapper<AiChatMessageEntity>()
                .eq("user_id", userId)
                .eq("role", "assistant")
                .eq("deleted", 0)
                .orderByDesc("id")
                .last("LIMIT $HISTORY_LIMIT")
        ).asReversed()

    private fun findStoredArtifact(userId: Long, uri: String): ArtifactInfo? =
        loadArtifactRows(userId)
            .asReversed()
            .firstNotNullOfOrNull { row ->
                parseProcessInfo(row.searchInfo).artifacts.firstOrNull { it.uri == uri }
            }

    private fun artifactFileName(stored: ArtifactInfo?, remoteName: String?, uri: String): String {
        val candidates = listOfNotNull(
            stored?.name,
            stored?.title,
            remoteName,
            uri.substringAfterLast('/')
        )
        return candidates
            .firstOrNull { it.isNotBlank() }
            ?.replace(Regex("""[\\/:*?"<>|\r\n]"""), "_")
            ?.take(120)
            ?: "artifact"
    }

    private fun contentDisposition(fileName: String): String {
        val ascii = fileName.replace(Regex("[^\\x20-\\x7E]"), "_").ifBlank { "artifact" }
        val encoded = URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20")
        return "attachment; filename=\"$ascii\"; filename*=UTF-8''$encoded"
    }

    /** agent:///workspace/{sessionId}/{文件名} → 沙箱内的绝对路径 */
    private fun artifactFsPath(uri: String): String {
        val path = uri.removePrefix(ARTIFACT_URI_PREFIX).trimStart('/')
        if (path.isBlank() || path.contains("..") || path.contains('\\')) {
            throw IllegalArgumentException("无效的产物地址")
        }
        return "/$path"
    }

    /** 单个 Assistant 回合的完整过程：搜索、工具、产物 */
    private data class ProcessInfo(
        val search: List<SearchEvent> = emptyList(),
        val tools: List<ToolStep> = emptyList(),
        val artifacts: List<ArtifactInfo> = emptyList()
    )

    /** 兼容旧数据（纯搜索数组）与新数据（{search,tools,artifacts}） */
    private fun parseProcessInfo(raw: String?): ProcessInfo {
        if (raw.isNullOrBlank()) return ProcessInfo()
        return runCatching {
            when (val parsed = JSONUtil.parse(raw)) {
                is JSONArray -> ProcessInfo(search = parseSearchEvents(parsed))
                is JSONObject -> {
                    val search = (parsed.get("search") as? JSONArray)?.let { parseSearchEvents(it) }
                        ?: emptyList()
                    val tools = (parsed.get("tools") as? JSONArray)?.mapNotNull { item ->
                        val obj = item as? JSONObject ?: return@mapNotNull null
                        val id = obj.getStr("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        ToolStep(
                            id = id,
                            name = obj.getStr("name"),
                            kind = obj.getStr("kind"),
                            status = obj.getStr("status"),
                            title = obj.getStr("title"),
                            query = obj.getStr("query")
                        )
                    } ?: emptyList()
                    val artifacts = (parsed.get("artifacts") as? JSONArray)?.mapNotNull { item ->
                        val obj = item as? JSONObject ?: return@mapNotNull null
                        toArtifactInfo(obj)
                    } ?: emptyList()
                    ProcessInfo(search = search, tools = tools, artifacts = artifacts)
                }

                else -> ProcessInfo()
            }
        }.onFailure { log.warn("解析历史过程失败: {}", it.message) }
            .getOrDefault(ProcessInfo())
    }

    private fun parseSearchEvents(array: JSONArray): List<SearchEvent> {
        val result = mutableListOf<SearchEvent>()
        array.forEach { item ->
            val obj = item as? JSONObject ?: return@forEach
            val type = obj.getStr("type")?.takeIf { it.isNotBlank() } ?: return@forEach
            val normalized = if (type == "query") "search" else type
            if (normalized == "start") return@forEach
            appendSearchStep(
                result,
                SearchEvent(
                    type = normalized,
                    query = obj.getStr("query")?.takeIf { it.isNotBlank() },
                    title = obj.getStr("title")?.takeIf { it.isNotBlank() },
                    url = obj.getStr("url")?.takeIf { it.isNotBlank() }
                )
            )
        }
        return result
    }

    private fun json(value: Any?): String = runCatching { objectMapper.writeValueAsString(value) }.getOrDefault("null")

    private fun doneJson(messageId: Long?, status: String): String =
        json(mapOf("assistantMessageId" to messageId, "status" to status))

    private fun currentUserId(): Long {
        val authentication = SecurityContextHolder.getContext().authentication
            ?: throw IllegalStateException("未登录")
        return (authentication.principal as CustomUserDetails).getUserId()
    }

    /**
     * SSE 写入器：PrintWriter 不抛 IO 异常，通过 checkError 判断客户端是否已断开。
     */
    private inner class Sse(private val writer: PrintWriter) {
        @Volatile
        var closed: Boolean = false
            private set

        fun send(event: String?, payload: String) {
            if (closed) return
            // 心跳线程与请求线程会并发写入，这里串行化避免 SSE 帧被截断
            synchronized(this) {
                if (closed) return
                try {
                    if (event != null) writer.write("event:$event\n")
                    writer.write("data:$payload\n\n")
                    writer.flush()
                    if (writer.checkError()) closed = true
                } catch (_: Exception) {
                    closed = true
                }
            }
        }

        /** SSE 注释行保活，同时探测客户端是否已断开 */
        @Synchronized
        fun ping() {
            if (closed) return
            try {
                writer.write(": ping\n\n")
                writer.flush()
                if (writer.checkError()) closed = true
            } catch (_: Exception) {
                closed = true
            }
        }
    }

    companion object {
        private const val SESSION_KEY_PREFIX = "ai.agent.session."
        private const val MAX_HISTORY = 30
        private const val HISTORY_LIMIT = 200
        private const val MAX_CONTEXT_MESSAGES = 12
        private const val MAX_HISTORY_CHARS = 12_000
        private const val MAX_IMAGES_FOR_AGENT = 3
        private const val MAX_SEARCH_STEPS = 80
        private const val MAX_SEARCH_SOURCES = 12
        private const val ARTIFACT_URI_PREFIX = "agent:///"
        private const val PROMPT_TIMEOUT_MS = 300_000L
        private const val HEARTBEAT_INTERVAL_MS = 10_000L
        private const val MAX_RECENT_REQUESTS = 200
        private const val RECENT_REQUEST_TTL_MS = 10 * 60 * 1000L
        private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        private val QUERY_KEYS = listOf(
            "query", "q", "searchQuery", "search_query", "keyword", "keywords", "text", "input", "prompt"
        )
        private val URL_KEYS = listOf("url", "link", "href")
        private val TITLE_KEYS = listOf("title", "name")
        private val MD_LINK = Regex("""\[([^\]]{1,120})]\((https?://[^\s)]+)\)""")
        private val BARE_URL = Regex("""https?://[^\s"'<>)\]]+""")
        private val TITLE_QUERY =
            Regex("""(?i)^(?:web\s*search|search(?:ing)?|联网搜索|搜索)[:：\s-]+(.+)$""")
    }
}
