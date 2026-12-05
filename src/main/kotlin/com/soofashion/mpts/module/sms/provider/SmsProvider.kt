package com.soofashion.mpts.module.sms.provider

interface SmsProvider {
    /** 服务商标识：aliyun/tencent/huawei */
    fun getType(): String

    /** 统一发送验证码方法 */
    fun sendCode(
        phone: String,
        signName: String,
        templateId: String,
        code: String? = null
    ): String
}