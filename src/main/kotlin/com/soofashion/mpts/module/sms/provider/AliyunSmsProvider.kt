package com.soofashion.mpts.module.sms.provider

import com.aliyun.auth.credentials.Credential
import com.aliyun.auth.credentials.provider.StaticCredentialProvider
import com.aliyun.sdk.service.dysmsapi20170525.AsyncClient
import com.aliyun.sdk.service.dysmsapi20170525.models.SendSmsRequest
import com.google.gson.Gson
import com.soofashion.mpts.common.config.SmsConfig
import darabonba.core.client.ClientOverrideConfiguration
import org.springframework.stereotype.Component

@Component
class AliyunSmsProvider(
    private val smsConfig: SmsConfig
) : SmsProvider {

    // 懒创建：空库启动时 sys_config 尚未建表，构造期读配置会失败
    private val client by lazy { initClient() }
    private val gson = Gson()

    override fun getType() = "aliyun"

    private fun initClient(): AsyncClient {
        // 单例客户端，只初始化一次
        val credential = Credential.builder()
            .accessKeyId(smsConfig.aliyunAccessKeyId)
            .accessKeySecret(smsConfig.aliyunAccessKeySecret)
            .build()

        return AsyncClient.builder()
            .region("cn-hangzhou")
            .credentialsProvider(StaticCredentialProvider.create(credential))
            .overrideConfiguration(ClientOverrideConfiguration.create().setEndpointOverride("dysmsapi.aliyuncs.com"))
            .build()
    }

    override fun sendCode(phone: String, signName: String, templateId: String, code: String?): String {
        val builder = SendSmsRequest.builder()
            .phoneNumbers(phone)
            .signName(signName)
            .templateCode(templateId)

        if (code != null) {
            builder.templateParam(gson.toJson(mapOf("code" to code)))
        }

        val request = builder.build()

        val resp = client.sendSms(request).get()
        if (resp.body.code != "OK") {
            throw RuntimeException("阿里云短信失败：${resp.body.message}")
        }

        return resp.body.requestId
    }
}