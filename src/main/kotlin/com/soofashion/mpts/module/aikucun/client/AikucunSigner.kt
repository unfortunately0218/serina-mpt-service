package com.soofashion.mpts.module.aikucun.client

import java.security.MessageDigest
import java.util.TreeMap

/**
 * 爱库存开放平台网关签名（纯函数，无 Spring 依赖，便于单测）。
 *
 * 规则（已用官方签名工具 5 组样本 100% 校验，见 docs/aikucun-integration.md）：
 * - 算法 SHA1，输出 40 位小写 hex；
 * - 待签名集合 = 公共参数(appid/format/interfaceName/noncestr/timestamp/version)
 *   + accessToken(有则) + GET 业务参数(顶层拍平) + POST 时整个 JSON 原文作为名为 body 的参数
 *   + appsecret；
 * - 按 key ASCII 升序 `key=value&...` 拼接；空值不加入；body 即便 `{}` 也加入；
 * - appsecret 与 body 只参与签名，不进 URL。
 */
object AikucunSigner {

    data class SignResult(
        /** 最终拼接出的待签名串（便于排查） */
        val raw: String,
        /** 40 位小写 hex 签名 */
        val sign: String
    )

    /**
     * @param timestamp 秒级 10 位时间戳字符串
     * @param bodyJson POST JSON 请求体原文；GET/文件上传传 null（按空 body 处理）
     * @param queryParams GET 业务参数（顶层拍平），POST 请求传空
     * @param accessToken 自研可空，ISV 必填
     */
    fun buildSign(
        appId: String,
        appSecret: String,
        interfaceName: String,
        timestamp: String,
        nonce: String,
        bodyJson: String? = null,
        queryParams: Map<String, String> = emptyMap(),
        accessToken: String? = null
    ): SignResult {
        // TreeMap 天然按 key 升序（ASCII）
        val p = TreeMap<String, String>()
        p["appid"] = appId
        p["format"] = "json"
        p["interfaceName"] = interfaceName
        p["noncestr"] = nonce
        p["timestamp"] = timestamp
        p["version"] = "1.0"
        if (!accessToken.isNullOrBlank()) p["accessToken"] = accessToken
        // GET 业务参数：空值不加入
        queryParams.forEach { (k, v) -> if (k.isNotBlank() && v.isNotEmpty()) p[k] = v }
        // POST：整个 JSON 原文作为 body；即使 "{}" 也加入
        if (!bodyJson.isNullOrEmpty()) p["body"] = bodyJson
        // appsecret 只参与签名
        p["appsecret"] = appSecret

        val raw = p.entries.joinToString("&") { "${it.key}=${it.value}" }
        return SignResult(raw, sha1Hex(raw))
    }

    private fun sha1Hex(input: String): String {
        val md = MessageDigest.getInstance("SHA-1")
        val bytes = md.digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            if (v < 0x10) sb.append('0')
            sb.append(v.toString(16))
        }
        return sb.toString()
    }
}
