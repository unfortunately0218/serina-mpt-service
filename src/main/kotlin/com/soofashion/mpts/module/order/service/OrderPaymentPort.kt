package com.soofashion.mpts.module.order.service

import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 待支付订单信息（由订单核心提供，payment 模块只读消费）。
 * 状态码：10 待支付 / 20 待发货。
 */
data class PayableOrderInfo(
    val orderNo: String,
    val buyerUserId: Long,
    val status: Int,
    val payAmount: BigDecimal,
    val subject: String,
    val createTime: LocalDateTime,
    val expireTime: LocalDateTime
)

/**
 * 确认收款命令
 */
data class ConfirmPaymentCommand(
    val orderNo: String,
    val channel: String,
    val transactionNo: String,
    val amount: BigDecimal,
    val paidAt: LocalDateTime,
    val notifyRaw: String
)

/**
 * 确认收款结果
 */
data class ConfirmPaymentResult(
    val success: Boolean,
    val alreadyPaid: Boolean,
    val status: Int,
    val message: String
)

/**
 * 订单核心对外暴露的支付端口。
 *
 * 注意：本接口由订单核心（module/order）维护。此处按双方约定的契约逐字落地，
 * 仅为让并行开发的 payment 模块可独立编译；订单核心侧请勿重复创建同文件，
 * 若已有同内容文件请以其为准、保持单一来源。
 */
interface OrderPaymentPort {
    /** 查询可支付订单；不存在或状态非待支付时返回 null。 */
    fun getPayableOrder(orderNo: String): PayableOrderInfo?

    /** 按订单号查询，不限状态（供支付状态轮询，支付成功后仍可返回 20/30/40 等）。 */
    fun getOrderByNo(orderNo: String): PayableOrderInfo?

    /** 幂等确认收款。 */
    fun confirmPayment(command: ConfirmPaymentCommand): ConfirmPaymentResult
}
