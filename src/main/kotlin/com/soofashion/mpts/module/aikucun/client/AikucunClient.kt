package com.soofashion.mpts.module.aikucun.client

import cn.hutool.http.HttpRequest
import com.soofashion.mpts.module.aikucun.config.AikucunConfigStore
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.net.URLEncoder
import java.util.UUID

/**
 * 爱库存开放平台统一网关客户端（基于 hutool HttpRequest）。
 *
 * - 公共参数全部走 query；业务参数走 JSON body（唯一确定字符串，同时用于签名与发送）；
 * - multipart 上传 file + sceneName(+fileTag)，按空 body 参与签名；
 * - 响应对 code/success/data 做容错解析，无论成败保留原始字符串。
 */
@Component
class AikucunClient(
    private val cfg: AikucunConfigStore,
    private val objectMapper: ObjectMapper
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // ====================== 对外接口 ======================

    /** POST JSON。bodyObject 为 null 时按空对象 {} 发送（仍参与签名）。 */
    fun jsonPost(interfaceName: String, bodyObject: Any? = null, accessToken: String? = null): JsonNode {
        val bodyJson = if (bodyObject == null) "{}" else objectMapper.writeValueAsString(bodyObject)
        val url = buildUrl(interfaceName, emptyMap(), bodyJson, accessToken)
        val raw = postJson(url, bodyJson)
        return parse(interfaceName, raw)
    }

    /** GET：业务参数顶层拍平，同时参与签名与 URL。 */
    fun get(interfaceName: String, queryParams: Map<String, String>, accessToken: String? = null): JsonNode {
        val url = buildUrl(interfaceName, queryParams, null, accessToken)
        val raw = get(url)
        return parse(interfaceName, raw)
    }

    /**
     * multipart 文件上传（图片）。multipart 不带 body 参数（按空 body 签名）。
     * @param sceneName mainpic / detailpic ...
     * @param fileTag 可选
     */
    fun multipartUpload(
        interfaceName: String,
        fileName: String,
        bytes: ByteArray,
        contentType: String,
        sceneName: String,
        fileTag: String? = null,
        accessToken: String? = null
    ): JsonNode {
        val url = buildUrl(interfaceName, emptyMap(), null, accessToken)
        val req = HttpRequest.post(url)
            .form("file", bytes, fileName)
            .form("sceneName", sceneName)
            .timeout(30000)
        if (!fileTag.isNullOrBlank()) req.form("fileTag", fileTag)
        val raw = try {
            req.execute().body() ?: ""
        } catch (e: Exception) {
            log.error("aikucun 接口[$interfaceName]multipart 网络异常", e)
            throw AikucunApiException(interfaceName, null, "网络/HTTP异常: ${e.message}", null)
        }
        return parse(interfaceName, raw)
    }

    // ====================== 内部 ======================

    private fun postJson(url: String, bodyJson: String): String = try {
        HttpRequest.post(url)
            .header("Content-Type", "application/json; charset=utf-8")
            .body(bodyJson)
            .timeout(20000)
            .execute().body() ?: ""
    } catch (e: Exception) {
        log.error("aikucun 接口网络异常 url={}", url, e)
        throw AikucunApiException(url, null, "网络/HTTP异常: ${e.message}", null)
    }

    private fun get(url: String): String = try {
        HttpRequest.get(url).timeout(20000).execute().body() ?: ""
    } catch (e: Exception) {
        log.error("aikucun 接口网络异常 url={}", url, e)
        throw AikucunApiException(url, null, "网络/HTTP异常: ${e.message}", null)
    }

    /**
     * 构造带公共参数 + sign 的完整 URL。
     * appsecret / body 只参与签名，不进 URL。
     */
    private fun buildUrl(
        interfaceName: String,
        queryParams: Map<String, String>,
        bodyJson: String?,
        accessToken: String?
    ): String {
        val appId = cfg.appId()
        val appSecret = cfg.appSecret()
        if (appId.isBlank() || appSecret.isBlank()) {
            throw AikucunApiException(interfaceName, null, "未配置 AppID/AppSecret", null)
        }
        val nonce = UUID.randomUUID().toString().replace("-", "")
        val ts = (System.currentTimeMillis() / 1000).toString()
        val sign = AikucunSigner.buildSign(
            appId = appId,
            appSecret = appSecret,
            interfaceName = interfaceName,
            timestamp = ts,
            nonce = nonce,
            bodyJson = bodyJson,
            queryParams = queryParams,
            accessToken = accessToken
        )

        val q = LinkedHashMap<String, String>()
        q["appid"] = appId
        q["format"] = "json"
        q["interfaceName"] = interfaceName
        q["noncestr"] = nonce
        q["timestamp"] = ts
        q["version"] = "1.0"
        if (!accessToken.isNullOrBlank()) q["accessToken"] = accessToken
        queryParams.forEach { (k, v) -> if (k.isNotBlank() && v.isNotEmpty()) q[k] = v }
        q["sign"] = sign.sign

        val query = q.entries.joinToString("&") {
            "${it.key}=${URLEncoder.encode(it.value, Charsets.UTF_8)}"
        }
        return "${cfg.gateway()}?$query"
    }

    private fun parse(interfaceName: String, raw: String): JsonNode {
        log.debug("aikucun[{}] raw={}", interfaceName, raw)
        val node = try {
            objectMapper.readTree(raw)
        } catch (e: Exception) {
            throw AikucunApiException(interfaceName, null, "响应不是合法JSON", raw)
        }
        if (!isSuccess(node)) {
            val code = node.get("code")?.asText()
            val rawMsg = node.get("msg")?.asText()
                ?: node.get("message")?.asText()
                ?: node.get("errorMsg")?.asText()
                ?: node.get("errorMessage")?.asText()
                ?: "平台返回失败"
            val msg = friendlyMessage(interfaceName, code, rawMsg)
            throw AikucunApiException(interfaceName, code, msg, raw)
        }
        return node
    }

    /** 平台错误码 -> 友好文案（按当前 env 描述），其余原样返回 */
    private fun friendlyMessage(interfaceName: String, code: String?, rawMsg: String): String {
        val env = cfg.env()
        return when (code) {
            "A0005" -> {
                if (env.equals("prod", ignoreCase = true)) {
                    "当前 AppID 在所选环境（生产）不存在，该凭证疑似沙箱应用；请在系统配置切换环境或更换正式凭证"
                } else {
                    "当前 AppID 在所选环境（沙箱）不存在，该凭证疑似正式应用；请在系统配置切换环境或更换沙箱凭证"
                }
            }
            "A0009" -> "平台未匹配到该接口（可能未在当前环境部署）：$interfaceName"
            else -> rawMsg
        }
    }

    /** 容错成功判定：优先 success 布尔，再看 code（兼容 0/00000/200/success）；都没有视为成功。 */
    private fun isSuccess(node: JsonNode?): Boolean {
        if (node == null || node.isNull) return false
        node.get("success")?.asBoolean()?.let { return it }
        val code = node.get("code")?.asText()?.trim()
        if (!code.isNullOrEmpty()) {
            return code == "0" || code == "00000" ||
                code.equals("200", ignoreCase = true) ||
                code.equals("success", ignoreCase = true)
        }
        return true
    }
}
