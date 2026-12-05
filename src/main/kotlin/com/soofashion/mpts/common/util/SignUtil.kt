package com.soofashion.mpts.common.util

import org.apache.commons.codec.digest.HmacAlgorithms
import org.apache.commons.codec.digest.HmacUtils
import kotlin.math.abs

object SignUtil {

    /**
     * 生成签名
     */
    fun generateSign(
        method: String,
        path: String,
        query: String,
        body: String,
        timestamp: String,
        nonce: String,
        appSecret: String
    ): String {

        val signStr = buildString {
            append(method.uppercase())
            append("\n")
            append(path)
            append("\n")
            append(query)
            append("\n")
            append(body)
            append("\n")
            append(timestamp)
            append("\n")
            append(nonce)
        }

        val signStrDebug = buildString {
            append(method.uppercase())
            append("\n")
            append(path)
            append("\n")
            append(query)
            append("\n")
            append(body)
            append("\n")
            append(timestamp)
            append("\n")
            append(nonce)
        }

        return HmacUtils(
            HmacAlgorithms.HMAC_SHA_256,
            appSecret
        ).hmacHex(signStr).lowercase()
    }

    /**
     * 时间戳校验
     */
    fun isTimestampExpired(
        timestamp: Long,
        expireMs: Long = 5 * 60 * 1000
    ): Boolean {

        return abs(System.currentTimeMillis() - timestamp) > expireMs
    }
}