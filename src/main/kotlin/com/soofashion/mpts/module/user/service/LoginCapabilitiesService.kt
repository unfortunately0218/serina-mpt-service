package com.soofashion.mpts.module.user.service

import com.soofashion.mpts.module.system.service.SysConfigService
import org.springframework.stereotype.Service

/**
 * 登录页能力开关：判断短信/邮件验证码登录是否就绪。
 *
 * 用于登录页决定是否显示「验证码登录」入口：
 * - 短信或邮件渠道任一配置齐全，即可用；
 * - verify.log-only=true（联调）时无需真实渠道，验证码写日志并回传 devCode，两者均视为可用。
 */
@Service
class LoginCapabilitiesService(
    private val sysConfigService: SysConfigService
) {
    /** 登录页能力开关 */
    data class Capabilities(
        val codeLoginEnabled: Boolean,
        val smsEnabled: Boolean,
        val emailEnabled: Boolean
    )

    private fun v(key: String): String = sysConfigService.getValue(key, "").trim()

    private fun logOnly(): Boolean = sysConfigService.getValue("verify.log-only", "true").toBoolean()

    /** 短信：签名 + 登录模板 + 当前 provider 凭证齐全 */
    private fun smsReady(): Boolean {
        if (v("sms.sign_name").isBlank() || v("sms.template.login").isBlank()) return false
        return when (v("sms.current_provider")) {
            "aliyun" ->
                v("sms.aliyun.access_key_id").isNotBlank() &&
                    v("sms.aliyun.access_key_secret").isNotBlank()
            "tencent" ->
                v("sms.tencent.secret_id").isNotBlank() &&
                    v("sms.tencent.secret_key").isNotBlank() &&
                    v("sms.tencent.sdk_app_id").isNotBlank()
            "volcengine" ->
                v("sms.volcengine.account").isNotBlank() &&
                    v("sms.volcengine.access_key_id").isNotBlank() &&
                    v("sms.volcengine.access_key_secret").isNotBlank()
            else -> false
        }
    }

    /** 邮件：SMTP 或云邮件渠道就绪 */
    private fun emailReady(): Boolean {
        return when (v("ses.current_provider")) {
            "smtp" ->
                v("ses.smtp.host").isNotBlank() &&
                    v("ses.smtp.username").isNotBlank() &&
                    v("ses.smtp.password").isNotBlank()
            "aliyun" ->
                v("ses.aliyun.access_key_id").isNotBlank() &&
                    v("ses.aliyun.access_key_secret").isNotBlank() &&
                    v("ses.email_address").isNotBlank() &&
                    v("ses.template.login").isNotBlank()
            "tencent" ->
                v("ses.tencent.secret_id").isNotBlank() &&
                    v("ses.tencent.secret_key").isNotBlank() &&
                    v("ses.email_address").isNotBlank() &&
                    v("ses.template.login").isNotBlank()
            "volcengine" ->
                v("ses.volcengine.account").isNotBlank() &&
                    v("ses.volcengine.access_key_id").isNotBlank() &&
                    v("ses.volcengine.access_key_secret").isNotBlank() &&
                    v("ses.email_address").isNotBlank() &&
                    v("ses.template.login").isNotBlank()
            else -> false
        }
    }

    fun getCapabilities(): Capabilities {
        // 联调 log-only 模式：无需真实渠道，手机/邮箱验证码都可走日志
        val logOnly = logOnly()
        val sms = logOnly || smsReady()
        val email = logOnly || emailReady()
        return Capabilities(
            codeLoginEnabled = sms || email,
            smsEnabled = sms,
            emailEnabled = email
        )
    }
}
