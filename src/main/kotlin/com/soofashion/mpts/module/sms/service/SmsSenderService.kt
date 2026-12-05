package com.soofashion.mpts.module.sms.service

import com.soofashion.mpts.common.config.SmsConfig
import com.soofashion.mpts.module.sms.provider.SmsProvider
import org.springframework.stereotype.Service

@Service
class SmsSenderService(
    private val smsConfig: SmsConfig,
    private val providers: List<SmsProvider> // 自动注入所有实现类
) {
    // 缓存服务商映射
    private val providerMap: Map<String, SmsProvider> = providers.associateBy { it.getType() }

    // 获取当前启用的短信服务商
    private fun currentProvider(): SmsProvider {
        val type = smsConfig.currentProvider
        return providerMap[type] ?: throw RuntimeException("未配置短信服务商：$type")
    }

    // 统一发送方法
    private fun sendCode(
        phone: String,
        templateId: String,
        errorMsg: String,
        code: String
    ): String {
        if (templateId.isBlank()) throw RuntimeException("短信$errorMsg")
        return currentProvider().sendCode(
            phone = phone,
            signName = smsConfig.signName,
            templateId = templateId,
            code = code
        )
    }

    // 业务方法
    fun sendLoginCode(phone: String, code: String) =
        sendCode(phone, smsConfig.loginTemplate, "登录模板未配置", code)

    fun sendRegisterCode(phone: String, code: String) =
        sendCode(phone, smsConfig.registerTemplate, "注册模板未配置", code)

    fun sendChangePasswordCode(phone: String, code: String) =
        sendCode(phone, smsConfig.changePwdTemplate, "修改密码验证码模板未配置", code)

    fun sendChangePhoneCode(phone: String, code: String) =
        sendCode(phone, smsConfig.changePhoneTemplate, "修改手机号验证码模板未配置", code)

    fun sendChangeEmailCode(phone: String, code: String) =
        sendCode(phone, smsConfig.changeEmailTemplate, "修改邮箱验证码模板未配置", code)

}