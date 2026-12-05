package com.soofashion.mpts.common.util

object StringUtil {
    private const val DEFAULT_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"

    /**
     * 生成指定长度的随机安全字符串
     */
    fun generateRandomString(length: Int, chars: String = DEFAULT_CHARS): String {
        return (1..length)
            .map { chars.random() }
            .joinToString("")
    }
}