package com.soofashion.mpts.module.wps.service

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.soofashion.mpts.module.system.service.SysConfigService
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration

class WpsException(message: String) : RuntimeException(message)

data class WpsSheetInfo(
    val name: String = "",
    val sheetId: String = "",
    val sheetIdx: Int = 0,
    val visible: Boolean = true,
    val rowFrom: Int = 0,
    val rowTo: Int = 0,
    val colFrom: Int = 0,
    val colTo: Int = 0
)

data class WpsCell(
    val row: Int,
    val col: Int,
    val text: String,
    val number: Double?
)

/**
 * 金山文档开放平台 HTTP 客户端：OAuth2 换发令牌 + 个人文档列表 + WPS 表格单元格读取。
 * 文档：https://developer.kdocs.cn
 */
@Component
class WpsApiClient(
    private val objectMapper: ObjectMapper,
    private val sysConfigService: SysConfigService
) {
    private val log = LoggerFactory.getLogger(WpsApiClient::class.java)

    companion object {
        private const val HOST = "https://developer.kdocs.cn"
        private const val AUTH_PAGE = "https://developer.kdocs.cn/h5/auth"
        private const val SCOPE = "access_personal_files"
        private const val GROUP = "wps"

        private const val KEY_APP_ID = "wps.app_id"
        private const val KEY_APP_SECRET = "wps.app_secret"
        private const val KEY_ACCESS_TOKEN = "wps.access_token"
        private const val KEY_REFRESH_TOKEN = "wps.refresh_token"
        private const val KEY_EXPIRE_AT = "wps.token_expire_at"
        private const val KEY_AUTHORIZED_AT = "wps.authorized_at"

        private val http: HttpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build()
    }

    fun appId(): String = sysConfigService.getValue(KEY_APP_ID).trim()

    fun appSecret(): String = sysConfigService.getValue(KEY_APP_SECRET).trim()

    fun configured(): Boolean = appId().isNotBlank() && appSecret().isNotBlank()

    fun authorized(): Boolean =
        sysConfigService.getValue(KEY_REFRESH_TOKEN).isNotBlank() ||
            sysConfigService.getValue(KEY_ACCESS_TOKEN).isNotBlank()

    fun authorizedAt(): String? =
        sysConfigService.getValue(KEY_AUTHORIZED_AT).trim().takeIf { it.isNotBlank() }

    fun buildAuthUrl(redirectUri: String, state: String): String {
        if (!configured()) throw WpsException("请先在系统配置中填写 WPS 开放平台 AppID / AppSecret")
        val query = listOf(
            "app_id" to appId(),
            "scope" to SCOPE,
            "redirect_uri" to redirectUri,
            "state" to state
        ).joinToString("&") { (k, v) -> "$k=${encode(v)}" }
        return "$AUTH_PAGE?$query"
    }

    /** 授权回调：code 换 access_token / refresh_token */
    fun exchangeCode(code: String) {
        if (code.isBlank()) throw WpsException("授权码不能为空")
        val data = getJson(
            "/api/v1/oauth2/access_token",
            listOf("code" to code, "app_id" to appId(), "app_key" to appSecret())
        )
        saveTokens(data)
        if (sysConfigService.getValue(KEY_REFRESH_TOKEN).isBlank()) {
            throw WpsException("金山文档未返回 refresh_token，请重新授权")
        }
    }

    /** 返回可用的 access_token，临期自动续期 */
    fun accessToken(): String {
        val token = sysConfigService.getValue(KEY_ACCESS_TOKEN).trim()
        val expireAt = sysConfigService.getValue(KEY_EXPIRE_AT).trim().toLongOrNull() ?: 0L
        val now = System.currentTimeMillis() / 1000
        if (token.isNotBlank() && expireAt > now + 300) return token
        return refreshAccessToken()
    }

    private fun refreshAccessToken(): String {
        val refresh = sysConfigService.getValue(KEY_REFRESH_TOKEN).trim()
        if (refresh.isBlank()) throw WpsException("尚未授权金山文档，请先完成授权")
        val body = objectMapper.createObjectNode().apply {
            put("app_key", appSecret())
            put("refresh_token", refresh)
        }
        val data = postJson(
            "/api/v1/oauth2/refresh_token",
            listOf("app_id" to appId()),
            objectMapper.writeValueAsString(body)
        )
        saveTokens(data)
        return sysConfigService.getValue(KEY_ACCESS_TOKEN).trim().also {
            if (it.isBlank()) throw WpsException("金山文档刷新令牌失败，请重新授权")
        }
    }

    private fun saveTokens(data: JsonNode) {
        val access = data.path("access_token").asText("").trim()
        val refresh = data.path("refresh_token").asText("").trim()
        val expiresIn = data.path("expires_in").asLong(0)
        if (access.isBlank()) throw WpsException("金山文档未返回 access_token")
        val updates = mutableListOf(
            KEY_ACCESS_TOKEN to access,
            KEY_EXPIRE_AT to (System.currentTimeMillis() / 1000 + expiresIn.coerceAtLeast(3600)).toString()
        )
        if (refresh.isNotBlank()) updates += KEY_REFRESH_TOKEN to refresh
        updates += KEY_AUTHORIZED_AT to java.time.LocalDateTime.now().toString()
        sysConfigService.upsertValues(updates)
    }

    /** 个人文档列表（扁平），含文档名与 file_token；只取文件，忽略文件夹/群组 */
    fun listFiles(keyword: String? = null, max: Int = 1000): List<Pair<String, Pair<String, Long>>> {
        val token = accessToken()
        val result = mutableListOf<Pair<String, Pair<String, Long>>>()
        var offset: Int? = null
        var filter: String? = null
        var pages = 0
        while (result.size < max && pages < 10) {
            val query = mutableListOf(
                "access_token" to token,
                "count" to "200",
                "order" to "desc",
                "order_by" to "mtime",
                "ignore" to "folder",
                "ignore" to "group"
            )
            offset?.let { query += "offset" to it.toString() }
            filter?.let { query += "filter" to it }
            val data = getJson("/api/v1/openapi/personal/files/flat", query)
            val files = data.path("files")
            if (!files.isArray) break
            files.forEach { file ->
                val name = file.path("fname").asText("").trim()
                val id = file.path("id").path("open_id").asText("").trim()
                val mtime = file.path("mtime").asLong(0)
                if (name.isNotBlank() && id.isNotBlank()) {
                    if (keyword.isNullOrBlank() || name.contains(keyword, ignoreCase = true)) {
                        result += name to (id to mtime)
                    }
                }
            }
            val next = data.path("next_offset").asInt(-1)
            filter = data.path("next_filter").asText("").takeIf { it.isNotBlank() }
            if (next < 0) break
            offset = next
            pages++
        }
        return result
    }

    /** 文档名（用于展示） */
    fun fileTitle(fileToken: String): String? = runCatching {
        val data = getJson(
            "/api/v1/openapi/personal/files/$fileToken/simple/info",
            listOf("access_token" to accessToken())
        )
        data.path("fname").asText("").takeIf { it.isNotBlank() }
            ?: data.path("file").path("fname").asText("").takeIf { it.isNotBlank() }
    }.onFailure { log.debug("读取金山文档信息失败：{}", it.message) }.getOrNull()

    fun sheets(fileToken: String): List<WpsSheetInfo> {
        val data = callEtWithFallback("/api/v1/openapi/et/$fileToken/sheets", "/api/v1/openapi/ksheet/$fileToken/sheets")
        val infos = data.path("sheets_info")
        if (!infos.isArray) return emptyList()
        return infos.map { node ->
            WpsSheetInfo(
                name = node.path("sheet_name").asText(""),
                sheetId = node.path("sheet_id").asText(""),
                sheetIdx = node.path("sheet_idx").asInt(0),
                visible = !node.has("is_visible") || node.path("is_visible").asBoolean(true),
                rowFrom = node.path("row_from").asInt(0),
                rowTo = node.path("row_to").asInt(0),
                colFrom = node.path("col_from").asInt(0),
                colTo = node.path("col_to").asInt(0)
            )
        }
    }

    fun cells(
        fileToken: String,
        sheetIdx: Int,
        rowFrom: Int,
        rowTo: Int,
        colFrom: Int,
        colTo: Int
    ): List<WpsCell> {
        if (rowTo < rowFrom || colTo < colFrom) return emptyList()
        val query = mutableListOf(
            "access_token" to accessToken(),
            "row_from" to rowFrom.toString(),
            "row_to" to rowTo.toString(),
            "col_from" to colFrom.toString(),
            "col_to" to colTo.toString()
        )
        val data = callEtWithFallback(
            "/api/v1/openapi/et/$fileToken/sheets/$sheetIdx/cells",
            "/api/v1/openapi/ksheet/$fileToken/sheets/$sheetIdx/cells",
            query
        )
        val cells = data.path("cells")
        if (!cells.isArray) return emptyList()
        return cells.mapNotNull { node ->
            val row = node.path("row_from").asInt(-1)
            val col = node.path("col_from").asInt(-1)
            if (row < 0 || col < 0) return@mapNotNull null
            val text = node.path("cell_text").asText("").trim()
            val origin = node.path("origin_cell_value")
            val number = when {
                origin.isNumber -> origin.asDouble()
                origin.isTextual -> origin.asText("").trim().toDoubleOrNull()
                else -> text.toDoubleOrNull()
            }
            WpsCell(row, col, text, number)
        }
    }

    private fun callEtWithFallback(
        etPath: String,
        ksheetPath: String,
        extraQuery: List<Pair<String, String>> = emptyList()
    ): JsonNode {
        val query = mutableListOf("access_token" to accessToken()) + extraQuery
        return try {
            getJson(etPath, query)
        } catch (e: WpsException) {
            getJson(ksheetPath, query)
        }
    }

    private fun getJson(path: String, query: List<Pair<String, String>>): JsonNode {
        val url = HOST + path + if (query.isEmpty()) "" else "?" + query.joinToString("&") { (k, v) -> "$k=${encode(v)}" }
        val request = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(30))
            .header("Accept", "application/json")
            .GET()
            .build()
        return execute(request)
    }

    private fun postJson(path: String, query: List<Pair<String, String>>, body: String): JsonNode {
        val url = HOST + path + if (query.isEmpty()) "" else "?" + query.joinToString("&") { (k, v) -> "$k=${encode(v)}" }
        val request = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(30))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
            .build()
        return execute(request)
    }

    private fun execute(request: HttpRequest): JsonNode {
        val response = try {
            http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
        } catch (e: Exception) {
            throw WpsException("连接金山文档失败：${e.message}")
        }
        if (response.statusCode() !in 200..299) {
            throw WpsException("金山文档接口 HTTP ${response.statusCode()}")
        }
        val root = try {
            objectMapper.readTree(response.body())
        } catch (e: Exception) {
            throw WpsException("金山文档返回内容无法解析")
        }
        val code = root.path("code").asInt(0)
        if (code != 0) {
            val msg = root.path("msg").asText("").ifBlank { root.path("message").asText("") }
            throw WpsException("金山文档接口错误 $code${if (msg.isBlank()) "" else "：$msg"}")
        }
        return root.path("data")
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")
}
