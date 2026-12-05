package com.soofashion.mpts.common.config

import com.soofashion.mpts.module.system.service.SysConfigService
import org.springframework.stereotype.Component

/**
 * 邮件渠道配置。
 *
 * 发件人邮箱与模板按服务商分库存放：ses.<provider>.email_address、ses.<provider>.template.<业务>；
 * SMTP 渠道沿用 ses.smtp.from 作为发件人。旧的通用键（ses.email_address、ses.template.*）只作兜底读取。
 */
@Component
class SesConfig(
    private val sysConfigService: SysConfigService
) {
    // 当前启用的邮件服务商：smtp/aliyun/tencent/volcengine
    val currentProvider: String
        get() = sysConfigService.getValue("ses.current_provider")

    private val provider: String
        get() = currentProvider.ifBlank { "smtp" }

    /** 当前服务商的发件人邮箱；SMTP 用 ses.smtp.from */
    val emailAddress: String
        get() = if (provider == "smtp") {
            firstNonBlank("ses.smtp.from", "ses.email_address")
        } else {
            providerValue("email_address", "ses.email_address")
        }

    // 模板（当前服务商）
    val loginTemplate: String get() = templateValue("login")
    val registerTemplate: String get() = templateValue("register")
    val changePwdTemplate: String get() = templateValue("change_password")
    val changePhoneTemplate: String get() = templateValue("change_phone_number")
    val changeEmailTemplate: String get() = templateValue("change_email")

    // 阿里云配置
    val aliyunAccessKeyId: String get() = sysConfigService.getValue("ses.aliyun.access_key_id")
    val aliyunAccessKeySecret: String get() = sysConfigService.getValue("ses.aliyun.access_key_secret")

    // 腾讯云配置（邮件推送 SES 只需 SecretId/SecretKey，无 SDK AppId）
    val tencentSecretId: String get() = sysConfigService.getValue("ses.tencent.secret_id")
    val tencentSecretKey: String get() = sysConfigService.getValue("ses.tencent.secret_key")
    val tencentRegion: String
        get() = sysConfigService.getValue("ses.tencent.region", "ap-hongkong").ifBlank { "ap-hongkong" }

    // 火山引擎配置
    val volcengineAccount: String get() = sysConfigService.getValue("ses.volcengine.account")
    val volcengineAccessKeyId: String get() = sysConfigService.getValue("ses.volcengine.access_key_id")
    val volcengineAccessKeySecret: String get() = sysConfigService.getValue("ses.volcengine.access_key_secret")

    // SMTP 配置（默认邮件渠道）
    val smtpHost: String get() = sysConfigService.getValue("ses.smtp.host")
    val smtpPort: Int get() = sysConfigService.getValue("ses.smtp.port", "465").toIntOrNull() ?: 465
    val smtpSsl: Boolean get() = sysConfigService.getValue("ses.smtp.ssl", "true").toBoolean()
    val smtpAuth: Boolean get() = sysConfigService.getValue("ses.smtp.auth", "true").toBoolean()
    val smtpUsername: String get() = sysConfigService.getValue("ses.smtp.username")
    val smtpPassword: String get() = sysConfigService.getValue("ses.smtp.password")
    val smtpFrom: String get() = sysConfigService.getValue("ses.smtp.from")

    private fun providerValue(field: String, legacyKey: String): String {
        val value = sysConfigService.getValue("ses.$provider.$field")
        return if (value.isNotBlank()) value else sysConfigService.getValue(legacyKey)
    }

    private fun templateValue(type: String): String =
        providerValue("template.$type", "ses.template.$type")

    private fun firstNonBlank(vararg keys: String): String =
        keys.firstNotNullOfOrNull { sysConfigService.getValue(it).takeIf(String::isNotBlank) } ?: ""
}
