package com.soofashion.mpts.module.ai.controller

import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.ai.client.WorkbuddyAcpClient
import com.soofashion.mpts.module.ai.client.WorkbuddyCapiClient
import com.soofashion.mpts.module.ai.service.AiAttachmentService
import com.soofashion.mpts.module.ai.service.AiChatService
import com.soofashion.mpts.module.ai.service.AiContextService
import com.soofashion.mpts.module.system.service.SysConfigService
import com.soofashion.mpts.module.user.security.CustomUserDetails
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

/**
 * AI 聊天接口（需登录）。
 */
@RestController
@RequestMapping("/api/ai")
class AiChatController(
    private val aiChatService: AiChatService,
    private val aiAttachmentService: AiAttachmentService,
    private val sysConfigService: SysConfigService,
    private val workbuddyCapiClient: WorkbuddyCapiClient,
    private val aiContextService: AiContextService
) {

    data class ChatRequest(
        val messages: List<AiChatService.ChatMessageDTO>? = null,
        val thinking: Boolean = true,
        val webSearch: Boolean = true,
        /** 编辑重发时被编辑的用户消息 id，该 id 及之后的消息会被软删除 */
        val replaceFromId: Long? = null,
        /** 客户端生成的请求标识，自动重连时复用，后端据此覆盖上一轮残留消息 */
        val requestId: String? = null
    )

    /**
     * 流式聊天（SSE）。前端使用 fetch + ReadableStream 消费。
     */
    @RequiresPermission("ai:chat")
    @PostMapping("/chat/stream")
    fun chatStream(@RequestBody request: ChatRequest, response: HttpServletResponse) {
        val messages = request.messages.orEmpty()
        if (messages.isEmpty()) {
            response.contentType = "text/event-stream;charset=UTF-8"
            response.writer.write("event:error\ndata:\"消息列表不能为空\"\n\n")
            response.writer.write("event:done\ndata:\"\"\n\n")
            response.writer.flush()
            return
        }
        aiChatService.streamChat(
            messages = messages,
            thinking = request.thinking,
            webSearch = request.webSearch,
            replaceFromId = request.replaceFromId,
            requestId = request.requestId,
            response = response
        )
    }

    /**
     * 当前用户的历史消息（自动保存，清空为软删除）。
     */
    @RequiresPermission("ai:chat")
    @GetMapping("/chat/history")
    fun chatHistory(): ResponseResult<List<AiChatService.HistoryItem>> =
        ResponseResult.success(aiChatService.history(currentUserId()))

    /**
     * 本次会话的全部产物（本地持久化 + 沙箱补齐）。
     */
    @RequiresPermission("ai:chat")
    @GetMapping("/chat/artifacts")
    fun chatArtifacts(): ResponseResult<List<AiChatService.ArtifactInfo>> =
        ResponseResult.success(aiChatService.sessionArtifacts(currentUserId()))

    data class ArtifactDownloadRequest(val uri: String? = null)

    /**
     * 下载会话产物：后端代取，浏览器不接触沙箱凭证。
     */
    @RequiresPermission("ai:chat")
    @PostMapping("/chat/artifact/download")
    fun downloadArtifact(
        @RequestBody body: ArtifactDownloadRequest,
        response: HttpServletResponse
    ) {
        try {
            aiChatService.downloadArtifact(currentUserId(), body.uri.orEmpty(), response)
        } catch (e: Exception) {
            if (response.isCommitted) return
            throw IllegalArgumentException(downloadErrorMessage(e))
        }
    }

    private fun downloadErrorMessage(e: Exception): String = when (e) {
        is WorkbuddyAcpClient.AcpHttpException -> when (e.status) {
            401, 403 -> "没有权限下载该产物，请确认 AI 会话仍然有效"
            else -> "产物下载失败（${e.status}）"
        }

        else -> e.message ?: "产物下载失败"
    }

    /**
     * 清空聊天记录（软删除，不物理删除）。
     */
    @RequiresPermission("ai:chat")
    @PostMapping("/chat/clear")
    fun clearChatHistory(): ResponseResult<Boolean> {
        aiChatService.clearHistory(currentUserId())
        return ResponseResult.success(true)
    }

    data class PreferenceRequest(
        val thinking: Boolean = true,
        val webSearch: Boolean = true
    )

    /**
     * 读取当前用户的联网搜索 / 深度思考开关。
     */
    @RequiresPermission("ai:chat")
    @GetMapping("/chat/preferences")
    fun chatPreferences(): ResponseResult<AiChatService.PreferenceDTO> =
        ResponseResult.success(aiChatService.preferences(currentUserId()))

    /**
     * 保存当前用户的联网搜索 / 深度思考开关。
     */
    @RequiresPermission("ai:chat")
    @PutMapping("/chat/preferences")
    fun saveChatPreferences(@RequestBody body: PreferenceRequest): ResponseResult<Boolean> {
        aiChatService.savePreferences(currentUserId(), body.thinking, body.webSearch)
        return ResponseResult.success(true)
    }

    /**
     * 上传聊天附件（图片或文档，≤5MB/20MB）。
     */
    @RequiresPermission("ai:chat")
    @PostMapping("/chat/upload")
    fun uploadAttachment(
        @org.springframework.web.bind.annotation.RequestParam("file") file: MultipartFile
    ): ResponseResult<AiAttachmentService.AttachmentDTO> {
        return try {
            ResponseResult.success(aiAttachmentService.upload(file))
        } catch (e: IllegalArgumentException) {
            ResponseResult.error(e.message ?: "文件上传失败")
        } catch (e: Exception) {
            ResponseResult.error("文件上传失败: ${e.message}")
        }
    }

    /**
     * 读取 WorkBuddy 接入配置（SecretKey / MCP 令牌脱敏）。
     */
    @RequiresPermission("system:config:view")
    @GetMapping("/config")
    fun getConfig(): ResponseResult<Map<String, String>> {
        val keys = CONFIG_KEYS
        val config = keys.associateWith { key ->
            val value = sysConfigService.getValue(key)
            if (key in MASKED_KEYS) maskValue(value) else value
        }
        return ResponseResult.success(config)
    }

    /**
     * 保存 WorkBuddy 接入配置。
     * 保存后清空 Agent 会话缓存，使控制台连接器绑定等改动对新会话生效。
     */
    @RequiresPermission("system:config:write")
    @PutMapping("/config")
    fun saveConfig(@RequestBody body: Map<String, String>): ResponseResult<Boolean> {
        val entries = body.entries
            .filter { it.key in CONFIG_KEYS }
            .map { it.key to (it.value?.trim() ?: "") }
        if (entries.isEmpty()) return ResponseResult.error("没有有效的配置项")
        // 脱敏值不覆盖
        if (entries.any { it.first == WorkbuddyCapiClient.KEY_SECRET_KEY && it.second.contains("****") }) {
            return ResponseResult.error("请先填写真实的 SecretKey，不要提交脱敏值")
        }
        sysConfigService.upsertValues(entries)
        workbuddyCapiClient.clearTokenCache()
        aiChatService.resetAgentSessions()
        return ResponseResult.success(true)
    }

    data class TestConfigRequest(
        val secretId: String? = null,
        val secretKey: String? = null,
        val region: String? = null,
        val enterpriseId: String? = null,
        val agentId: String? = null,
        val versionId: String? = null
    )

    /**
     * 测试 WorkBuddy 接入：校验 TC3 签名、Agent 归属与数据面凭证。
     * 请求中未提供或为脱敏值时，使用已保存的配置。
     */
    @RequiresPermission("system:config:view")
    @PostMapping("/config/test")
    fun testConfig(@RequestBody body: TestConfigRequest): ResponseResult<String> {
        val saved = workbuddyCapiClient.credentials()
        val credentials = saved.copy(
            secretId = body.secretId.realOr(saved.secretId),
            secretKey = body.secretKey.realOr(saved.secretKey),
            region = body.region?.trim()?.takeIf { it.isNotBlank() } ?: saved.region,
            enterpriseId = body.enterpriseId?.trim()?.takeIf { it.isNotBlank() } ?: saved.enterpriseId,
            agentId = body.agentId?.trim()?.takeIf { it.isNotBlank() } ?: saved.agentId,
            versionId = body.versionId?.trim()?.takeIf { it.isNotBlank() } ?: saved.versionId
        )
        return try {
            ResponseResult.success(workbuddyCapiClient.testConnection(credentials))
        } catch (e: WorkbuddyCapiClient.WorkbuddyApiException) {
            ResponseResult.error("腾讯云接口返回错误：${e.code} ${e.message}")
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "连接失败")
        }
    }

    private fun String?.realOr(fallback: String): String {
        val value = this?.trim().orEmpty()
        return if (value.isBlank() || value.contains("****")) fallback else value
    }

    /**
     * Managed Agents 系统提示词：只读展示，供复制到 WorkBuddy 控制台的 Agent 版本配置。
     * 实时业务数据由本站每轮对话注入，不写进控制台。
     */
    @RequiresPermission("system:config:view")
    @GetMapping("/prompt")
    fun getPrompt(): ResponseResult<Map<String, String>> =
        ResponseResult.success(mapOf("content" to aiContextService.buildManagedAgentPrompt()))

    private fun maskValue(v: String): String {
        if (v.isBlank()) return ""
        if (v.length <= 8) return "****"
        return v.take(6) + "****" + v.takeLast(4)
    }

    private fun currentUserId(): Long {
        val authentication = SecurityContextHolder.getContext().authentication
            ?: throw IllegalStateException("未登录")
        return (authentication.principal as CustomUserDetails).getUserId()
    }

    private companion object {
        val CONFIG_KEYS = listOf(
            WorkbuddyCapiClient.KEY_SECRET_ID,
            WorkbuddyCapiClient.KEY_SECRET_KEY,
            WorkbuddyCapiClient.KEY_REGION,
            WorkbuddyCapiClient.KEY_ENTERPRISE_ID,
            WorkbuddyCapiClient.KEY_AGENT_ID,
            WorkbuddyCapiClient.KEY_VERSION_ID,
            "ai.systemPrompt"
        )
        val MASKED_KEYS = setOf(WorkbuddyCapiClient.KEY_SECRET_KEY)
    }
}
