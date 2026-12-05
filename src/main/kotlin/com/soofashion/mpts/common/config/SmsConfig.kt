package com.soofashion.mpts.common.config

import com.soofashion.mpts.module.system.service.SysConfigService
import org.springframework.stereotype.Component

/**
 * 短信渠道配置。
 *
 * 签名与模板按服务商分库存放：sms.<provider>.sign_name、sms.<provider>.template.<业务>，
 * 旧的通用键（sms.sign_name、sms.template.*）只作为兜底读取，配置页不再写入。
 */
@Component
class SmsConfig(
    private val sysConfigService: SysConfigService
) {
    // 当前启用的短信服务商：aliyun/tencent/volcengine
    val currentProvider: String
        get() = sysConfigService.getValue("sms.current_provider")

    private val provider: String
        get() = currentProvider.ifBlank { "aliyun" }

    // 短信签名（当前服务商）
    val signName: String
        get() = providerValue("sign_name", "sms.sign_name")

    // 模板（当前服务商）
    val loginTemplate: String get() = templateValue("login")
    val registerTemplate: String get() = templateValue("register")
    val changePwdTemplate: String get() = templateValue("change_password")
    val changePhoneTemplate: String get() = templateValue("change_phone_number")
    val changeEmailTemplate: String get() = templateValue("change_email")

    // 阿里云配置
    val aliyunAccessKeyId: String get() = sysConfigService.getValue("sms.aliyun.access_key_id")
    val aliyunAccessKeySecret: String get() = sysConfigService.getValue("sms.aliyun.access_key_secret")

    // 腾讯云配置
    val tencentSecretId: String get() = sysConfigService.getValue("sms.tencent.secret_id")
    val tencentSecretKey: String get() = sysConfigService.getValue("sms.tencent.secret_key")
    val tencentSdkAppId: String get() = sysConfigService.getValue("sms.tencent.sdk_app_id")

    // 火山引擎配置
    val volcengineAccount: String get() = sysConfigService.getValue("sms.volcengine.account")
    val volcengineAccessKeyId: String get() = sysConfigService.getValue("sms.volcengine.access_key_id")
    val volcengineAccessKeySecret: String get() = sysConfigService.getValue("sms.volcengine.access_key_secret")

    private fun providerValue(field: String, legacyKey: String): String {
        val value = sysConfigService.getValue("sms.$provider.$field")
        return value.ifBlank { sysConfigService.getValue(legacyKey) }
    }

    private fun templateValue(type: String): String =
        providerValue("template.$type", "sms.template.$type")
}
