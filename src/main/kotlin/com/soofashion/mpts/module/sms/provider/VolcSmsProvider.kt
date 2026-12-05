package com.soofashion.mpts.module.sms.provider

import com.soofashion.mpts.common.config.SmsConfig
import com.volcengine.model.request.SmsSendRequest
import com.volcengine.service.sms.SmsService
import com.volcengine.service.sms.SmsServiceInfoConfig
import com.volcengine.service.sms.impl.SmsServiceImpl
import org.springframework.stereotype.Component

@Component
class VolcSmsProvider(
    private val smsConfig: SmsConfig
): SmsProvider {
    // 懒创建：空库启动时 sys_config 尚未建表，构造期读配置会失败
    private val smsService: SmsService by lazy {
        SmsServiceImpl.getInstance(
            SmsServiceInfoConfig(smsConfig.volcengineAccessKeyId, smsConfig.volcengineAccessKeySecret)
        )
    }

    override fun getType() = "volcengine"

    override fun sendCode(phone: String, signName: String, templateId: String, code: String?): String {
        val req = SmsSendRequest()
        req.setPhoneNumbers(phone)
        req.setSmsAccount(smsConfig.volcengineAccount)
        req.setTemplateId(templateId)
        req.setSign(signName)

        if (code != null) {
            val param: MutableMap<String?, String?> = HashMap()
            param.put("code", code)
            req.setTemplateParamByMap(param)
        }

        val response = smsService.sendV2(req)
        val meta = response.responseMetadata

        // SendSms(v2) 成功时顶层 code 为 null，错误统一放在 responseMetadata.error
        val err = meta?.error
        if (err != null) {
            throw RuntimeException("火山短信发送失败[${err.code}] ${err.message}")
        }

        return response.result?.messageId?.firstOrNull()
            ?: meta?.requestId
            ?: ""
    }
}