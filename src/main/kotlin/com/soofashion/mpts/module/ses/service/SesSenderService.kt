package com.soofashion.mpts.module.ses.service

import com.soofashion.mpts.common.config.SesConfig
import com.soofashion.mpts.module.ses.provider.SesProvider
import org.springframework.stereotype.Service

@Service
class SesSenderService(
    private val sesConfig: SesConfig,
    private val providers: List<SesProvider> // 自动注入所有实现（smtp/aliyun/tencent）
) {
    // 缓存服务商映射
    private val providerMap: Map<String, SesProvider> = providers.associateBy { it.getType() }

    // 获取当前启用的邮箱服务商
    private fun currentProvider(): SesProvider {
        val type = sesConfig.currentProvider
        return providerMap[type] ?: throw RuntimeException("未配置邮箱服务商：$type")
    }

    // 统一发送方法
    private fun sendCode(
        mail: String,
        templateId: String,
        errorMsg: String,
        code: String
    ): String {
        val provider = currentProvider()
        // SMTP 渠道使用内置 HTML 模板，不依赖模板 ID；云渠道必须配置模板
        if (provider.getType() != "smtp" && templateId.isBlank()) {
            throw RuntimeException("邮件$errorMsg")
        }
        val from = sesConfig.emailAddress
        return provider.sendCode(
            mail = mail,
            fromEmailAddress = from,
            templateId = templateId,
            code = code
        )
    }

    // 业务方法
    fun sendLoginCode(mail: String, code: String) =
        sendCode(mail, sesConfig.loginTemplate, "登录模板未配置", code)

    fun sendRegisterCode(mail: String, code: String) =
        sendCode(mail, sesConfig.registerTemplate, "注册模板未配置", code)

    fun sendChangePasswordCode(mail: String, code: String) =
        sendCode(mail, sesConfig.changePwdTemplate, "修改密码验证码模板未配置", code)

    fun sendChangePhoneCode(mail: String, code: String) =
        sendCode(mail, sesConfig.changePhoneTemplate, "换绑手机验证码模板未配置", code)

    fun sendChangeEmailCode(mail: String, code: String) =
        sendCode(mail, sesConfig.changeEmailTemplate, "换绑邮箱验证码模板未配置", code)
}
