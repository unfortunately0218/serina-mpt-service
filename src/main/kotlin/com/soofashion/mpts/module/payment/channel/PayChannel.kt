package com.soofashion.mpts.module.payment.channel

import com.soofashion.mpts.module.order.service.PayableOrderInfo
import java.math.BigDecimal
import java.time.LocalDateTime

/** 统一下单结果返回给前端 */
data class PrepayResult(
    val channel: String,
    /** QR=展示二维码(codeUrl) / URL=跳转支付页(payUrl) */
    val payType: String,
    val codeUrl: String? = null,
    val payUrl: String? = null,
    val orderNo: String,
    val amount: BigDecimal
)

/** 渠道回调的归一化请求（headers 不区分大小写由 controller 展平） */
data class NotifyRequest(
    val headers: Map<String, String>,
    /** 表单参数（支付宝验签需要全量参数） */
    val params: Map<String, String>,
    /** 原始请求体（微信 AES-GCM 解密需要） */
    val body: String
)

/** 验签/解密并解析后的回调结果 */
data class VerifiedNotify(
    val success: Boolean,
    val orderNo: String? = null,
    val transactionNo: String? = null,
    val amount: BigDecimal? = null,
    val paidAt: LocalDateTime? = null,
    val raw: String
)

/** 主动查单结果 */
data class ChannelQueryResult(
    val paid: Boolean,
    val orderNo: String? = null,
    val transactionNo: String? = null,
    val amount: BigDecimal? = null,
    val paidAt: LocalDateTime? = null
)

/** 配置缺失/未开启：由 PaymentService 捕获后返回结构化错误，不抛 500 */
class PayConfigException(message: String) : RuntimeException(message)

/**
 * 支付通道抽象。每笔交易的幂等编排（Redis 锁、订单状态校验、流水去重、写 payment_record）
 * 由 PaymentService 统一负责；通道只负责“请求组装 / 验签解密 / 主动查单”。
 */
interface PayChannel {
    /** 通道编码：alipay / wechat / mock */
    fun code(): String

    /** 通道是否启用（且凭证齐全） */
    fun available(): Boolean

    /** 创建支付，返回支付链接/二维码 */
    fun createPayment(order: PayableOrderInfo): PrepayResult

    /** 验签 + 解密 + 解析回调 */
    fun parseNotify(req: NotifyRequest): VerifiedNotify

    /** 主动查单兜底；渠道未支付/查询失败返回 paid=false */
    fun queryOrder(orderNo: String): ChannelQueryResult?
}
