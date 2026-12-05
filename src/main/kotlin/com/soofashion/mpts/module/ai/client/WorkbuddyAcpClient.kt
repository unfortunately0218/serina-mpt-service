package com.soofashion.mpts.module.ai.client

import cn.hutool.json.JSONArray
import cn.hutool.json.JSONObject
import cn.hutool.json.JSONUtil
import jakarta.annotation.PreDestroy
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong

/**
 * WorkBuddy Managed Agents 数据面客户端：ACP over Streamable HTTP。
 *
 * 每次提问建立一条短连接（GET 收 SSE、POST 发 JSON-RPC、DELETE 关闭），
 * 会话本身由控制面创建后长期复用。
 */
@Component
class WorkbuddyAcpClient {

    private val log = LoggerFactory.getLogger(javaClass)

    data class Callbacks(
        val onContent: (String) -> Unit,
        val onReasoning: (String) -> Unit = {},
        /** 工具调用 / 状态更新；调用方按 id 合并进度 */
        val onTool: (ToolUpdate) -> Unit = {},
        /** 会话产物新增 / 更新 / 删除；调用方按 uri 合并 */
        val onArtifact: (ArtifactUpdate) -> Unit = {},
        val onStatus: (String) -> Unit = {},
        /** 前端断开或超时后返回 true */
        val shouldAbort: () -> Boolean = { false },
        /** 等待回复期间的保活回调，用于探测前端连接是否已断开 */
        val onKeepAlive: () -> Unit = {}
    )

    /**
     * ACP tool_call / tool_call_update 的结构化摘要。
     * tool_call_update 只带增量字段，name/kind 可能为空，由调用方按 id 合并。
     */
    data class ToolUpdate(
        val id: String,
        val name: String? = null,
        /** read / edit / execute / search / fetch / other */
        val kind: String? = null,
        /** pending / in_progress / completed / failed */
        val status: String? = null,
        val title: String? = null,
        val rawInput: String? = null,
        val rawOutput: String? = null
    )

    /**
     * 会话产物（Agent 生成的图片 / 文档 / 报表等）。
     * uri 形如 agent:///artifacts/report.xlsx，event 为 created / updated / deleted。
     */
    data class ArtifactUpdate(
        val event: String,
        val uri: String,
        /** media / plan / tasks / overview */
        val type: String? = null,
        val name: String? = null,
        val title: String? = null,
        val description: String? = null,
        val mimeType: String? = null,
        val size: Long? = null,
        val url: String? = null
    )

    data class PromptResult(
        val stopReason: String,
        /** 服务端拒绝原因（stopReason=refusal 时有值） */
        val errorMessage: String? = null,
        val usage: Map<String, Any?> = emptyMap()
    )

    class AcpHttpException(val status: Int, val body: String) :
        RuntimeException("ACP HTTP $status: ${body.take(300)}")

    class AcpRpcException(message: String) : RuntimeException(message)

    private val http: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(30))
        .version(HttpClient.Version.HTTP_1_1)
        .build()

    private val executor: ExecutorService = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "workbuddy-acp").apply { isDaemon = true }
    }

    /**
     * 完成一轮对话：建连 → initialize → session/load → session/prompt。
     *
     * @return 本轮结果；用户中断或超时返回 stopReason=cancelled，不抛异常。
     */
    fun prompt(
        endpointUrl: String,
        sessionId: String,
        token: String,
        blocks: List<JSONObject>,
        timeoutMs: Long,
        callbacks: Callbacks
    ): PromptResult {
        val url = endpointUrl.trimEnd('/') + ACP_PATH
        AcpConnection(url, sessionId, token, callbacks).use { connection ->
            connection.open()
            val initResult = connection.rpc(
                "initialize",
                JSONObject()
                    .set("protocolVersion", 1)
                    .set(
                        "clientCapabilities",
                        JSONObject().set(
                            "fs",
                            JSONObject().set("readTextFile", false).set("writeTextFile", false)
                        )
                    ),
                INIT_TIMEOUT_MS
            )
            val canLoad = initResult.getJSONObject("result")
                ?.getJSONObject("agentCapabilities")
                ?.getBool("loadSession")
            if (canLoad == false) {
                throw IllegalStateException("ACP 接入点不支持 session/load，无法载入已有会话")
            }
            connection.rpc(
                "session/load",
                JSONObject()
                    .set("sessionId", sessionId)
                    .set("cwd", "/workspace")
                    .set("mcpServers", JSONArray()),
                INIT_TIMEOUT_MS
            )
            return connection.prompt(
                JSONArray().apply { blocks.forEach { add(it) } },
                timeoutMs
            )
        }
    }

    private inner class AcpConnection(
        private val url: String,
        private val sessionId: String,
        private val token: String,
        private val callbacks: Callbacks
    ) : AutoCloseable {

        private val pending = ConcurrentHashMap<Long, CompletableFuture<JSONObject>>()
        private val usage = ConcurrentHashMap<String, Any?>()
        private val nextId = AtomicLong(0)

        /** POST 返回的 SSE 流（prompt 期间），关闭连接时一并关闭 */
        private val streams = ConcurrentHashMap.newKeySet<InputStream>()

        @Volatile
        private var connectionId: String = ""

        @Volatile
        private var closed = false

        /** session/load 会回放历史消息，只有本轮回合开始后才转发输出 */
        @Volatile
        private var acceptingOutput = false

        fun open() {
            val request = builder()
                .header("Accept", "text/event-stream")
                .GET()
                .build()
            val response = http.send(request, HttpResponse.BodyHandlers.ofInputStream())
            if (response.statusCode() != 200) {
                val body = readLimited(response.body())
                throw AcpHttpException(response.statusCode(), body)
            }
            val id = response.headers().firstValue("acp-connection-id").orElse("")
            if (id.isBlank()) {
                response.body().close()
                throw IllegalStateException("ACP 建连失败：响应头缺少 Acp-Connection-Id")
            }
            connectionId = id
            val body = response.body()
            streams.add(body)
            executor.execute { readSse(body) }
        }

        fun rpc(method: String, params: JSONObject, timeoutMs: Long): JSONObject {
            val id = nextId.incrementAndGet()
            val waiter = CompletableFuture<JSONObject>()
            pending[id] = waiter
            val message = JSONObject()
                .set("jsonrpc", "2.0")
                .set("id", id)
                .set("method", method)
                .set("params", params)
            try {
                send(message)
                return waiter.get(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                pending.remove(id)
                throw IllegalStateException("ACP $method 超时")
            } catch (e: ExecutionException) {
                throw (e.cause as? RuntimeException) ?: IllegalStateException(e.cause?.message ?: "ACP 调用失败")
            } finally {
                pending.remove(id)
            }
        }

        fun prompt(blocks: JSONArray, timeoutMs: Long): PromptResult {
            val id = nextId.incrementAndGet()
            val waiter = CompletableFuture<JSONObject>()
            pending[id] = waiter
            val params = JSONObject().set("sessionId", sessionId).set("prompt", blocks)
            val message = JSONObject()
                .set("jsonrpc", "2.0")
                .set("id", id)
                .set("method", "session/prompt")
                .set("params", params)
            acceptingOutput = true
            send(message)

            val deadline = System.currentTimeMillis() + timeoutMs
            var cancelSentAt: Long? = null
            var lastPingAt = System.currentTimeMillis()
            while (true) {
                try {
                    return parsePromptResult(waiter.get(200, TimeUnit.MILLISECONDS))
                } catch (_: TimeoutException) {
                    val now = System.currentTimeMillis()
                    if (now - lastPingAt >= KEEP_ALIVE_MS) {
                        lastPingAt = now
                        callbacks.onKeepAlive()
                    }
                    val aborted = callbacks.shouldAbort()
                    val timedOut = now > deadline
                    if (cancelSentAt == null && (aborted || timedOut)) {
                        cancelSentAt = now
                        runCatching { notify("session/cancel", JSONObject().set("sessionId", sessionId)) }
                            .onFailure { log.debug("发送 session/cancel 失败: {}", it.message) }
                    }
                    // 取消后给服务端 15 秒收尾，避免连接一直挂住
                    if (cancelSentAt != null && now - cancelSentAt!! > CANCEL_GRACE_MS) {
                        pending.remove(id)
                        return PromptResult(
                            stopReason = "cancelled",
                            errorMessage = if (timedOut) "本轮对话等待超时" else null,
                            usage = usage.toMap()
                        )
                    }
                } catch (e: ExecutionException) {
                    throw (e.cause as? RuntimeException) ?: IllegalStateException(e.cause?.message ?: "ACP 调用失败")
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw IllegalStateException("本轮对话被中断")
                }
            }
        }

        private fun parsePromptResult(message: JSONObject): PromptResult {
            message.getJSONObject("error")?.let {
                throw AcpRpcException(it.getStr("Message").orEmpty().ifBlank { it.toString() })
            }
            val result = message.getJSONObject("result") ?: JSONObject()
            @Suppress("UNCHECKED_CAST")
            (result.get("usage") as? Map<String, Any?>)?.forEach { (key, value) ->
                usage.putIfAbsent(key, value)
            }
            val meta = result.getJSONObject("_meta")
            return PromptResult(
                stopReason = result.getStr("stopReason") ?: "end_turn",
                errorMessage = extractRefusal(meta?.getStr("codebuddy.ai/errorMessage")),
                usage = usage.toMap()
            )
        }

        private fun send(message: JSONObject) {
            val request = builder()
                .header("Acp-Connection-Id", connectionId)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(message.toString(), StandardCharsets.UTF_8))
                .build()
            val response = http.send(request, HttpResponse.BodyHandlers.ofInputStream())
            val contentType = response.headers().firstValue("content-type").orElse("")
            when {
                response.statusCode() == 202 -> response.body().close()

                response.statusCode() == 200 && contentType.contains("application/json") -> {
                    val text = response.body().use { it.readBytes().toString(StandardCharsets.UTF_8) }
                    if (text.isNotBlank()) {
                        runCatching { onMessage(JSONUtil.parseObj(text)) }
                    }
                }

                response.statusCode() == 200 && contentType.contains("text/event-stream") -> {
                    val body = response.body()
                    streams.add(body)
                    executor.execute { readSse(body) }
                }

                else -> {
                    val body = readLimited(response.body())
                    throw AcpHttpException(response.statusCode(), body)
                }
            }
        }

        private fun notify(method: String, params: JSONObject) {
            val message = JSONObject()
                .set("jsonrpc", "2.0")
                .set("method", method)
                .set("params", params)
            runCatching { send(message) }
        }

        private fun builder(): HttpRequest.Builder = HttpRequest.newBuilder(URI.create(url))
            .header("Authorization", "Bearer $token")
            .header("X-Agent-Session-Id", sessionId)

        private fun readSse(stream: InputStream) {
            try {
                BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { reader ->
                    val data = StringBuilder()
                    var event = "message"
                    while (!closed) {
                        val line = reader.readLine() ?: break
                        when {
                            line.isEmpty() -> {
                                if (data.isNotEmpty()) {
                                    dispatch(event, data.toString())
                                    data.clear()
                                }
                                event = "message"
                            }

                            line.startsWith(":") -> Unit
                            line.startsWith("event:") -> event = line.substring(6).trim()
                            line.startsWith("data:") -> {
                                val chunk = line.substring(5).let { if (it.startsWith(" ")) it.substring(1) else it }
                                if (data.isNotEmpty()) data.append('\n')
                                data.append(chunk)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                if (!closed) log.debug("ACP SSE 流结束: {}", e.message)
            } finally {
                streams.remove(stream)
                runCatching { stream.close() }
            }
        }

        private fun dispatch(event: String, data: String) {
            if (event.isNotBlank() && event != "message") return
            val message = runCatching { JSONUtil.parseObj(data) }.getOrNull() ?: return
            onMessage(message)
        }

        private fun onMessage(message: JSONObject) {
            val method = message.getStr("method")
            val id = message.get("id")
            if (!method.isNullOrBlank()) {
                if (id != null) {
                    executor.execute { answerReverseRequest(message) }
                } else {
                    onNotification(method, message.getJSONObject("params") ?: JSONObject())
                }
                return
            }
            if (id == null) return
            val key = id.toString().toLongOrNull() ?: return
            pending.remove(key)?.complete(message)
        }

        private fun onNotification(method: String, params: JSONObject) {
            if (method == ARTIFACT_METHOD) {
                if (!acceptingOutput) return
                toArtifactUpdate(params)?.let(callbacks.onArtifact)
                return
            }
            if (method != "session/update") return
            val update = params.getJSONObject("update") ?: return
            val sessionUpdate = update.getStr("sessionUpdate")
            if (sessionUpdate == "usage_update") {
                listOf("inputTokens", "outputTokens", "cachedReadTokens", "cachedWriteTokens", "model", "used", "size")
                    .forEach { key -> update.get(key)?.let { usage[key] = it } }
                return
            }
            if (!acceptingOutput) return
            when (sessionUpdate) {
                "agent_message_chunk" -> {
                    val content = update.getJSONObject("content") ?: return
                    when (content.getStr("type")) {
                        "text" -> callbacks.onContent(content.getStr("text").orEmpty())
                        // Agent 直接引用的文件也登记为产物，保证回复里可下载
                        "resource_link" -> artifactFrom(content, "created")?.let(callbacks.onArtifact)
                        "resource" -> content.getJSONObject("resource")
                            ?.let { artifactFrom(it, "created") }
                            ?.let(callbacks.onArtifact)
                    }
                }

                "agent_thought_chunk" -> {
                    val content = update.getJSONObject("content") ?: return
                    if (content.getStr("type") == "text") {
                        callbacks.onReasoning(content.getStr("text").orEmpty())
                    }
                }

                "tool_call", "tool_call_update" -> {
                    toToolUpdate(update)?.let(callbacks.onTool)
                }

                "session_info_update" -> {
                    val status = update.getJSONObject("_meta")?.getJSONObject("codebuddy.ai")?.getStr("status")
                    if (status == "planning") callbacks.onStatus("正在规划…")
                    if (status == "working") callbacks.onStatus("正在处理…")
                }

                else -> Unit
            }
        }

        private fun toArtifactUpdate(params: JSONObject): ArtifactUpdate? {
            val artifact = params.getJSONObject("artifact") ?: return null
            val event = params.getStr("event")?.takeIf { it.isNotBlank() } ?: "created"
            return artifactFrom(artifact, event)
        }

        private fun artifactFrom(obj: JSONObject, event: String): ArtifactUpdate? {
            val uri = obj.getStr("uri")?.trim().orEmpty()
            if (uri.isBlank()) return null
            return ArtifactUpdate(
                event = event,
                uri = uri,
                type = obj.getStr("type"),
                name = obj.getStr("name"),
                title = obj.getStr("title"),
                description = obj.getStr("description"),
                mimeType = obj.getStr("mimeType"),
                size = (obj.get("size") as? Number)?.toLong(),
                url = obj.getStr("url")
            )
        }

        private fun toToolUpdate(update: JSONObject): ToolUpdate? {
            val id = update.getStr("toolCallId")
                ?: update.getStr("id")
                ?: update.getStr("title")
                ?: return null
            val meta = update.getJSONObject("_meta")
            return ToolUpdate(
                id = id,
                name = update.getStr("toolName")
                    ?: meta?.getStr("codebuddy.ai/toolName")
                    ?: update.getStr("title"),
                kind = update.getStr("kind"),
                status = update.getStr("status"),
                title = update.getStr("title"),
                rawInput = stringifyValue(update.get("rawInput"))
                    ?: stringifyValue(update.get("arguments"))
                    ?: stringifyValue(update.get("input")),
                rawOutput = stringifyValue(update.get("rawOutput"))
                    ?: stringifyValue(update.get("content"))
                    ?: stringifyValue(update.get("result"))
            )
        }

        /** rawInput/rawOutput 可能是对象或数组，统一转成 JSON 文本 */
        private fun stringifyValue(value: Any?): String? {
            val limit = MAX_TOOL_PAYLOAD
            return when (value) {
                null -> null
                is String -> value.take(limit)
                else -> value.toString().take(limit)
            }
        }

        private fun answerReverseRequest(request: JSONObject) {
            val id = request.get("id")
            val method = request.getStr("method")
            val result = when (method) {
                "session/request_permission" ->
                    JSONObject().set("outcome", JSONObject().set("outcome", "cancelled"))

                "_codebuddy.ai/question" ->
                    JSONObject().set(
                        "outcome",
                        JSONObject()
                            .set("outcome", "submitted")
                            .set("data", JSONObject().set("answers", JSONObject().set("_action", "skip_question")))
                    )

                else -> null
            }
            val message = if (result != null) {
                JSONObject().set("jsonrpc", "2.0").set("id", id).set("result", result)
            } else {
                JSONObject()
                    .set("jsonrpc", "2.0")
                    .set("id", id)
                    .set("error", JSONObject().set("code", -32601).set("message", "Method not found"))
            }
            runCatching { send(message) }.onFailure { log.debug("回复 Agent 反向请求失败: {}", it.message) }
        }

        override fun close() {
            closed = true
            runCatching {
                val request = builder()
                    .header("Acp-Connection-Id", connectionId)
                    .timeout(Duration.ofSeconds(5))
                    .DELETE()
                    .build()
                http.send(request, HttpResponse.BodyHandlers.discarding())
            }
            streams.forEach { runCatching { it.close() } }
            streams.clear()
            val error = IllegalStateException("ACP 连接已关闭")
            pending.values.forEach { it.completeExceptionally(error) }
            pending.clear()
        }
    }

    private fun extractRefusal(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val parsed = runCatching { JSONUtil.parseObj(raw) }.getOrNull() ?: return raw
        val details = parsed.getJSONObject("data")?.getStr("details")
        return details?.takeIf { it.isNotBlank() } ?: parsed.getStr("message") ?: raw
    }

    private fun readLimited(stream: InputStream): String {
        stream.use {
            val buffer = ByteArray(2048)
            val read = it.read(buffer)
            return if (read <= 0) "" else String(buffer, 0, read, StandardCharsets.UTF_8)
        }
    }

    @PreDestroy
    fun destroy() {
        executor.shutdownNow()
    }

    companion object {
        private const val ACP_PATH = "/v1/agents/acp"
        /** 会话产物变更通知（ACP 扩展方法） */
        private const val ARTIFACT_METHOD = "_codebuddy.ai/artifact"
        private const val INIT_TIMEOUT_MS = 30_000L
        private const val CANCEL_GRACE_MS = 15_000L
        private const val KEEP_ALIVE_MS = 15_000L
        private const val MAX_TOOL_PAYLOAD = 8_000
    }
}
