package com.soofashion.mpts.module.sms.provider

import com.soofashion.mpts.common.config.SmsConfig
import com.tencentcloudapi.common.Credential
import com.tencentcloudapi.common.profile.ClientProfile
import com.tencentcloudapi.sms.v20190711.SmsClient
import com.tencentcloudapi.sms.v20190711.models.SendSmsRequest
import org.springframework.stereotype.Component

@Component
class TencentSmsProvider(
    private val smsConfig: SmsConfig
) : SmsProvider {

    // 懒创建：空库启动时 sys_config 尚未建表，构造期读配置会失败
    private val client by lazy { initClient() }

    override fun getType() = "tencent"

    private fun initClient(): SmsClient {
        val cred = Credential(smsConfig.tencentSecretId, smsConfig.tencentSecretKey)
        val clientProfile = ClientProfile()
        return SmsClient(cred, "ap-beijing", clientProfile)
    }

    override fun sendCode(phone: String, signName: String, templateId: String, code: String?): String {
        val req = SendSmsRequest()
        req.phoneNumberSet = arrayOf(phone)
        req.templateID = templateId
        req.sign = signName
        req.smsSdkAppid = smsConfig.tencentSdkAppId

        if (code != null) {
            req.templateParamSet = arrayOf(code)
        }

        val resp = client.SendSms(req)
        if (resp.sendStatusSet?.first()?.code != "Ok") {
            throw RuntimeException("短信发送失败：${resp.sendStatusSet.first().message}")
        }
        return resp.requestId
    }
}