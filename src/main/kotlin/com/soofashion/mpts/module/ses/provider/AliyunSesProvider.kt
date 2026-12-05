package com.soofashion.mpts.module.ses.provider

import com.aliyun.auth.credentials.Credential
import com.aliyun.auth.credentials.provider.StaticCredentialProvider
import com.aliyun.sdk.service.dysmsapi20170525.AsyncClient
import com.aliyun.sdk.service.dysmsapi20170525.models.SendSmsRequest
import com.google.gson.Gson
import com.soofashion.mpts.common.config.SesConfig
import darabonba.core.client.ClientOverrideConfiguration
import kotlinx.coroutines.runBlocking
import org.springframework.stereotype.Component
import java.util.concurrent.CompletableFuture

@Component
class AliyunSesProvider(
    private val sesConfig: SesConfig
) : SesProvider {

    // 懒创建：空库启动时 sys_config 尚未建表，构造期读配置会失败
    private val client by lazy { initClient() }
    private val gson = Gson()

    override fun getType() = "aliyun"

    private fun initClient(): AsyncClient {
        val credential = Credential.builder()
            .accessKeyId(sesConfig.aliyunAccessKeyId)
            .accessKeySecret(sesConfig.aliyunAccessKeySecret)
            .build()

        return AsyncClient.builder()
            .region("cn-hangzhou")
            .credentialsProvider(StaticCredentialProvider.create(credential))
            // ✅ 短信接口endpoint
            .overrideConfiguration(ClientOverrideConfiguration.create().setEndpointOverride("dysmsapi.aliyuncs.com"))
            .build()
    }

    /**
     * 发送短信验证码
     * @param mail 这里实际是手机号，建议后续重命名phoneNumber
     * @param fromEmailAddress 短信场景无用，可以传signName【短信签名】
     * @param templateId 短信模板CODE
     * @param code 验证码
     * @return 返回阿里云RequestId，用于日志排查
     */
    override fun sendCode(mail: String, fromEmailAddress: String, templateId: String, code: String?): String {
        // 组装模板参数，阿里云短信模板变量一般是 {"code":"123456"}
        val templateParam = gson.toJson(mapOf("code" to code))

        val req = SendSmsRequest.builder()
            .phoneNumbers(mail)
            .signName(fromEmailAddress) // 短信签名
            .templateCode(templateId)
            .templateParam(templateParam)
            .build()

        val future: CompletableFuture<com.aliyun.sdk.service.dysmsapi20170525.models.SendSmsResponse> = client.sendSms(req)
        val resp = runBlocking { future.get() }

        val body = resp.body
        if ("OK" != body.code) {
            throw RuntimeException("短信发送失败")
        }

        // 返回requestId，方便排查日志
        return body.requestId
    }
}