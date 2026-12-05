package com.soofashion.mpts.module.ai.client

import cn.hutool.json.JSONArray
import cn.hutool.json.JSONObject
import cn.hutool.json.JSONUtil
import com.soofashion.mpts.module.system.service.SysConfigService
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.HexFormat
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 腾讯云 WorkBuddy Managed Agents 控制面客户端（API 3.0，TC3-HMAC-SHA256 签名）。
 *
 * 控制面只负责三件事：创建会话、取数据面 token、查询会话；对话本身走 ACP 数据面。
 */
@Component
class WorkbuddyCapiClient(
    private val sysConfigService: SysConfigService
) {

    private val log = LoggerFactory.getLogger(javaClass)

    data class Credentials(
        val secretId: String,
        val secretKey: String,
        val region: String = DEFAULT_REGION,
        val enterpriseId: String = "",
        val agentId: String,
        val versionId: String? = null
    ) {
        val host: String get() = "$SERVICE.$region.tencentcloudapi.com"
        val agentUrl: String get() = "https://$agentId.ma.workbuddy.cn"
    }

    data class CreatedSession(
        val sessionId: String,
        val endpointUrl: String,
        val versionId: String? = null
    )

    /** 会话物料（Agent 落盘并上传的文件），Status=READY 才能拿到下载链接 */
    data class Artifact(
        val artifactId: String,
        val fileName: String,
        val filePath: String,
        val size: Long?,
        val sha256: String?,
        val status: String?,
        val expiredTime: String?
    )

    data class ArtifactContent(val bytes: ByteArray, val fileName: String, val contentType: String?)

    private data class CachedToken(val token: String, val expireAt: Long, val fingerprint: String)

    private val http: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(30))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()

    @Volatile
    private var cachedToken: CachedToken? = null
    private val tokenLock = Any()

    fun credentials(): Credentials = Credentials(
        secretId = sysConfigService.getValue(KEY_SECRET_ID).trim(),
        secretKey = sysConfigService.getValue(KEY_SECRET_KEY).trim(),
        region = sysConfigService.getValue(KEY_REGION, DEFAULT_REGION).trim().ifBlank { DEFAULT_REGION },
        enterpriseId = sysConfigService.getValue(KEY_ENTERPRISE_ID).trim(),
        agentId = sysConfigService.getValue(KEY_AGENT_ID).trim(),
        versionId = sysConfigService.getValue(KEY_VERSION_ID).trim().ifBlank { null }
    )

    fun validate(cred: Credentials) {
        if (cred.secretId.isBlank() || cred.secretKey.isBlank()) {
            throw IllegalStateException("未配置腾讯云 SecretId / SecretKey，请在系统配置 → AI 助手中填写")
        }
        if (cred.agentId.isBlank()) {
            throw IllegalStateException("未配置 WorkBuddy AgentId，请在系统配置 → AI 助手中填写")
        }
    }

    /**
     * 创建会话。非幂等：每次调用都会拉起一个真实沙箱并计费，调用方负责复用已有会话。
     */
    fun createSession(cred: Credentials): CreatedSession {
        val payload = JSONObject().set("AgentId", cred.agentId)
        cred.versionId?.let { payload.set("VersionId", it) }
        val response = call(cred, "CreateAgentSession", payload)
        val sessionId = response.getStr("SessionId")
        if (sessionId.isNullOrBlank()) {
            throw IllegalStateException("WorkBuddy 未返回 SessionId")
        }
        val endpoint = response.getJSONArray("EndpointSet")
            ?.let { array ->
                (0 until array.size)
                    .map { array.getJSONObject(it) }
                    .firstOrNull { it.getStr("EndpointType") == "PUBLIC" }
                    ?.getStr("Url")
            }
            ?.trim()
            ?.trimEnd('/')
            ?.takeIf { it.startsWith("http") }
            ?: cred.agentUrl
        return CreatedSession(sessionId = sessionId, endpointUrl = endpoint, versionId = cred.versionId)
    }

    /**
     * 用户级数据面 access_token，可给该用户的多个会话共用；提前 5 分钟刷新。
     */
    fun accessToken(cred: Credentials, forceRefresh: Boolean = false): String {
        val fingerprint = fingerprint(cred)
        val now = System.currentTimeMillis()
        synchronized(tokenLock) {
            cachedToken?.let { cached ->
                if (!forceRefresh && cached.fingerprint == fingerprint && cached.expireAt - now > REFRESH_AHEAD_MS) {
                    return cached.token
                }
            }
            val response = call(cred, "DescribeUserAccessToken", JSONObject())
            val token = response.getStr("AccessToken")
            if (token.isNullOrBlank()) {
                throw IllegalStateException("未获取到数据面访问凭证，请确认腾讯云子账号已绑定 WorkBuddy 企业身份")
            }
            val expiresIn = (response.get("ExpiresIn") as? Number)?.toLong() ?: DEFAULT_TOKEN_SECONDS
            val ttlMs = maxOf(60L, expiresIn - 300L) * 1000L
            cachedToken = CachedToken(token, now + ttlMs, fingerprint)
            return token
        }
    }

    /**
     * 会话物料列表：沙箱里生成并上传的文件（含脚本生成的二进制文件）。
     * 分页拉取，只取前几页，避免异常会话把请求打爆。
     */
    fun listArtifacts(cred: Credentials, sessionId: String): List<Artifact> {
        val result = ArrayList<Artifact>()
        var offset = 0
        var page = 0
        while (page < MAX_ARTIFACT_PAGES) {
            val response = call(
                cred,
                "DescribeSessionArtifactList",
                JSONObject().set("SessionId", sessionId).set("Offset", offset).set("Limit", ARTIFACT_PAGE_SIZE)
            )
            val array = response.getJSONArray("ArtifactSet") ?: JSONArray()
            for (i in 0 until array.size) {
                val item = array.getJSONObject(i) ?: continue
                val id = item.getStr("ArtifactId").orEmpty().trim()
                if (id.isEmpty()) continue
                result.add(
                    Artifact(
                        artifactId = id,
                        fileName = item.getStr("FileName").orEmpty().trim(),
                        filePath = item.getStr("FilePath").orEmpty().trim(),
                        size = (item.get("FileSizeBytes") as? Number)?.toLong(),
                        sha256 = item.getStr("FileSha256")?.trim()?.lowercase(),
                        status = item.getStr("Status"),
                        expiredTime = item.getStr("ExpiredTime")
                    )
                )
            }
            if (array.size < ARTIFACT_PAGE_SIZE) break
            offset += ARTIFACT_PAGE_SIZE
            page++
        }
        return result
    }

    /**
     * 下载物料内容：控制面签发限时 COS 链接，由服务端代取，浏览器不接触云 API 凭证。
     */
    fun downloadArtifact(cred: Credentials, artifact: Artifact): ArtifactContent {
        val response = call(
            cred,
            "DescribeSessionArtifactDownloadUrl",
            JSONObject().set("ArtifactId", artifact.artifactId).set("ExpiredSeconds", DOWNLOAD_URL_SECONDS)
        )
        val url = response.getStr("DownloadUrl").orEmpty()
        if (!url.startsWith("https://")) {
            throw IllegalStateException("WorkBuddy 未返回该产物的下载链接")
        }
        val request = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(120))
            .GET()
            .build()
        val download = http.send(request, HttpResponse.BodyHandlers.ofByteArray())
        if (download.statusCode() !in 200..299) {
            log.warn("物料下载失败 artifactId={} HTTP={}", artifact.artifactId, download.statusCode())
            throw IllegalStateException("产物下载失败（${download.statusCode()}）")
        }
        val bytes = download.body() ?: ByteArray(0)
        val expectedSha = artifact.sha256
        if (!expectedSha.isNullOrBlank() && sha256Hex(bytes) != expectedSha) {
            log.warn("物料校验不符 artifactId={} 期望={} 实际={}", artifact.artifactId, expectedSha, sha256Hex(bytes))
            throw IllegalStateException("产物内容与记录不一致，请让 AI 重新生成")
        }
        return ArtifactContent(
            bytes = bytes,
            fileName = response.getStr("FileName").orEmpty().ifBlank { artifact.fileName },
            contentType = download.headers().firstValue("content-type").orElse(null)
        )
    }

    /**
     * 测试连接：校验 TC3 签名、Agent 归属与数据面 token。
     */
    fun testConnection(cred: Credentials): String {
        validate(cred)
        val filters = JSONArray().apply {
            add(JSONObject().set("Name", "AgentId").set("Values", JSONArray().apply { add(cred.agentId) }))
        }
        call(
            cred,
            "DescribeAgentSessionList",
            JSONObject().set("Filters", filters).set("Offset", 0).set("Limit", 1)
        )
        accessToken(cred, forceRefresh = true)
        return "连接成功，Agent 与会话凭证均可用"
    }

    fun clearTokenCache() {
        cachedToken = null
    }

    /**
     * 调用云 API。返回 Response 内层对象；业务错误转为异常。
     */
    private fun call(cred: Credentials, action: String, payload: JSONObject): JSONObject {
        val body = payload.toString()
        val timestamp = Instant.now().epochSecond
        val date = DATE_FORMAT.format(Instant.ofEpochSecond(timestamp).atZone(ZoneOffset.UTC))
        val signedHeaders = "content-type;host;x-tc-action"
        val canonicalHeaders = buildString {
            append("content-type:application/json; charset=utf-8\n")
            append("host:").append(cred.host).append('\n')
            append("x-tc-action:").append(action.lowercase()).append('\n')
        }
        val canonicalRequest = buildString {
            append("POST\n")
            append("/\n")
            append("\n")
            append(canonicalHeaders)
            append('\n')
            append(signedHeaders)
            append('\n')
            append(sha256Hex(body))
        }
        val stringToSign = buildString {
            append("TC3-HMAC-SHA256\n")
            append(timestamp).append('\n')
            append(date).append('/').append(SERVICE).append("/tc3_request\n")
            append(sha256Hex(canonicalRequest))
        }
        val secretDate = hmacSha256(("TC3" + cred.secretKey).toByteArray(StandardCharsets.UTF_8), date)
        val secretService = hmacSha256(secretDate, SERVICE)
        val secretSigning = hmacSha256(secretService, "tc3_request")
        val signature = HexFormat.of().formatHex(hmacSha256(secretSigning, stringToSign))
        val authorization = "TC3-HMAC-SHA256 Credential=${cred.secretId}/$date/$SERVICE/tc3_request, " +
            "SignedHeaders=$signedHeaders, Signature=$signature"

        val request = HttpRequest.newBuilder(URI.create("https://${cred.host}"))
            .timeout(Duration.ofSeconds(30))
            .header("Content-Type", "application/json; charset=utf-8")
            .header("X-TC-Action", action)
            .header("X-TC-Version", API_VERSION)
            .header("X-TC-Timestamp", timestamp.toString())
            .header("X-TC-Region", cred.region)
            .header("Authorization", authorization)
            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
            .build()

        val response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
        val root = runCatching { JSONUtil.parseObj(response.body()) }.getOrElse {
            throw IllegalStateException("WorkBuddy 接口返回异常（HTTP ${response.statusCode()}）")
        }
        val inner = root.getJSONObject("Response")
            ?: throw IllegalStateException("WorkBuddy 接口返回格式异常（HTTP ${response.statusCode()}）")
        val error = inner.getJSONObject("Error")
        if (error != null) {
            val code = error.getStr("Code").orEmpty()
            val message = error.getStr("Message").orEmpty()
            log.warn("WorkBuddy {} 调用失败: {} {}", action, code, message)
            throw WorkbuddyApiException(code, message)
        }
        return inner
    }

    private fun fingerprint(cred: Credentials): String =
        sha256Hex("${cred.secretId}|${cred.region}|${cred.secretKey}")

    private fun sha256Hex(value: String): String = sha256Hex(value.toByteArray(StandardCharsets.UTF_8))

    private fun sha256Hex(value: ByteArray): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        return HexFormat.of().formatHex(digest.digest(value))
    }

    private fun hmacSha256(key: ByteArray, value: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(value.toByteArray(StandardCharsets.UTF_8))
    }

    class WorkbuddyApiException(val code: String, message: String) : RuntimeException(message)

    companion object {
        private const val SERVICE = "workbuddyenterprise"
        private const val API_VERSION = "2026-07-09"
        const val DEFAULT_REGION = "ap-beijing"
        private const val DEFAULT_TOKEN_SECONDS = 3600L
        private const val REFRESH_AHEAD_MS = 5 * 60 * 1000L
        private const val ARTIFACT_PAGE_SIZE = 100
        private const val MAX_ARTIFACT_PAGES = 5
        private const val DOWNLOAD_URL_SECONDS = 300
        private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

        const val KEY_SECRET_ID = "ai.tencent.secretId"
        const val KEY_SECRET_KEY = "ai.tencent.secretKey"
        const val KEY_REGION = "ai.tencent.region"
        const val KEY_ENTERPRISE_ID = "ai.tencent.enterpriseId"
        const val KEY_AGENT_ID = "ai.tencent.agentId"
        const val KEY_VERSION_ID = "ai.tencent.versionId"
    }
}
