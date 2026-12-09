package com.soofashion.mpts.common.util

/**
 * 系统配置敏感项判定：统一「列表脱敏」与「落库加密」的口径，避免两处策略漂移。
 */
object SysConfigSensitivity {

    private val SENSITIVE = setOf(
        "pay.alipay.private_key", "pay.alipay.public_key",
        "pay.wechat.api_v3_key", "pay.wechat.private_key", "pay.wechat.cert_serial_no",
        "weather.uapi.key",
        "jwt.key"
    )

    /** 兜底：key 本身暗示凭证的也视为敏感（非 pay 前缀的自定义密钥类配置） */
    private val SENSITIVE_HINTS = listOf("private", "secret", "password", "api_v3", "access-key", "token")

    /** key 含敏感词但实际是普通数值配置，不参与脱敏 */
    private val NON_SENSITIVE = setOf("sign.secret.expire.hours", "wps.doc_token")

    /** 发信模板（短信/邮件）类配置一律不脱敏：模板 ID/CODE 不是凭证，需明文回显便于核对 */
    private val NON_SENSITIVE_HINTS = listOf(".template.")

    fun isSensitive(key: String): Boolean {
        val lower = key.lowercase()
        if (lower in NON_SENSITIVE) return false
        if (NON_SENSITIVE_HINTS.any { lower.contains(it) }) return false
        return lower in SENSITIVE || SENSITIVE_HINTS.any { lower.contains(it) }
    }

    fun mask(value: String): String {
        if (value.isBlank()) return ""
        if (value.length <= 8) return "****"
        return value.take(6) + "****" + value.takeLast(4)
    }
}
