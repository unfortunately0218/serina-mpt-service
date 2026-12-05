package com.soofashion.mpts.module.ses.provider

interface SesProvider {
    /** 服务商标识：aliyun/tencent/huawei */
    fun getType(): String

    /** 统一发送验证码方法 */
    fun sendCode(
        mail: String,
        fromEmailAddress: String,
        templateId: String,
        code: String? = null
    ): String
}