package com.soofashion.mpts.module.ses.provider

import com.google.gson.Gson
import com.soofashion.mpts.common.config.SesConfig
import com.tencentcloudapi.common.Credential
import com.tencentcloudapi.common.exception.TencentCloudSDKException
import com.tencentcloudapi.ses.v20201002.SesClient
import com.tencentcloudapi.ses.v20201002.models.SendEmailRequest
import com.tencentcloudapi.ses.v20201002.models.SendEmailResponse
import com.tencentcloudapi.ses.v20201002.models.Template
import org.springframework.stereotype.Component

@Component
class TencentSesProvider(
    private val sesConfig: SesConfig
) : SesProvider {

    private data class ClientKey(val secretId: String, val secretKey: String, val region: String)

    @Volatile
    private var cachedKey: ClientKey? = null

    @Volatile
    private var cachedClient: SesClient? = null

    override fun getType() = "tencent"

    /**
     * 客户端按当前凭证懒创建：配置保存后无需重启即可生效。
     */
    private fun client(): SesClient {
        val key = ClientKey(sesConfig.tencentSecretId, sesConfig.tencentSecretKey, sesConfig.tencentRegion)
        cachedClient?.let { if (cachedKey == key) return it }
        synchronized(this) {
            cachedClient?.let { if (cachedKey == key) return it }
            val created = SesClient(Credential(key.secretId, key.secretKey), key.region)
            cachedKey = key
            cachedClient = created
            return created
        }
    }

    override fun sendCode(mail: String, fromEmailAddress: String, templateId: String, code: String?): String {
        val secretId = sesConfig.tencentSecretId
        val secretKey = sesConfig.tencentSecretKey
        if (secretId.isBlank() || secretKey.isBlank()) {
            throw RuntimeException("腾讯云邮件 SecretId/SecretKey 未配置")
        }
        if (fromEmailAddress.isBlank()) {
            throw RuntimeException("发件人邮箱未配置")
        }
        val templateID = templateId.toLongOrNull()
            ?: throw RuntimeException("腾讯云邮件模板 ID 必须是数字：$templateId")

        val req = SendEmailRequest()
        req.fromEmailAddress = fromEmailAddress
        req.destination = arrayOf(mail)
        req.subject = if (code == null) "邮箱通知" else "邮箱验证码"
        req.triggerType = 1L

        val template = Template()
        template.templateID = templateID
        if (code != null) {
            template.templateData = Gson().toJson(mapOf("code" to code))
        }
        req.template = template

        try {
            val resp: SendEmailResponse = client().SendEmail(req)
            if (!resp.messageId.isNullOrEmpty()) return resp.messageId
            throw RuntimeException("发送失败")
        } catch (e: TencentCloudSDKException) {
            throw RuntimeException(explain(e), e)
        }
    }

    /**
     * 把腾讯云错误码翻译成可操作的提示；原始错误码和 RequestId 保留便于排查。
     */
    private fun explain(e: TencentCloudSDKException): String {
        val code = e.errorCode.orEmpty()
        val summary = when (code) {
            "AuthFailure.SignatureFailure", "AuthFailure.InvalidSecretId", "AuthFailure.SecretIdNotFound" ->
                "腾讯云凭证校验失败：请确认 SecretId/SecretKey 属于同一账号且已启用（邮件推送无需 AppID）"
            "AuthFailure.UnauthorizedOperation" ->
                "当前 SecretId 没有邮件推送（SES）权限，请为该账号授予 QcloudSESFullAccess 或相应权限"
            "FailedOperation.NotVerifiedEmailAddress", "FailedOperation.NotVerifiedDomain" ->
                "发件人邮箱或域名未在腾讯云邮件推送控制台验证"
            "InvalidParameterValue.TemplateID", "FailedOperation.TemplateNotFound" ->
                "模板 ID 在 ${sesConfig.tencentRegion} 地域不存在，请检查地域与模板配置"
            else -> "腾讯云邮件发送失败"
        }
        val requestId = e.requestId?.takeIf { it.isNotBlank() }?.let { "，RequestId=$it" }.orEmpty()
        return "$summary（错误码：$code$requestId）"
    }
}
