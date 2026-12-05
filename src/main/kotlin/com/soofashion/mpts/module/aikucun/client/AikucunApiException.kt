package com.soofashion.mpts.module.aikucun.client

/**
 * 爱库存平台业务返回失败异常（网络/HTTP 异常也统一包成业务异常）。
 */
class AikucunApiException(
    val interfaceName: String,
    val platformCode: String?,
    val platformMsg: String?,
    val raw: String?
) : RuntimeException(
    "aikucun 接口[$interfaceName]调用失败 code=$platformCode msg=$platformMsg"
)
