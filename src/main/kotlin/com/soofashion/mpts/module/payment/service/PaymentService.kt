package com.soofashion.mpts.module.payment.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.order.service.ConfirmPaymentCommand
import com.soofashion.mpts.module.order.service.OrderPaymentPort
import com.soofashion.mpts.module.order.service.PayableOrderInfo
import com.soofashion.mpts.module.payment.channel.NotifyRequest
import com.soofashion.mpts.module.payment.channel.PayChannel
import com.soofashion.mpts.module.payment.channel.PayConfigException
import com.soofashion.mpts.module.payment.channel.PrepayResult
import com.soofashion.mpts.module.payment.config.PayConfigStore
import com.soofashion.mpts.module.payment.dao.PaymentRecordMapper
import com.soofashion.mpts.module.payment.entity.PaymentRecordEntity
import org.slf4j.LoggerFactory
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.time.LocalDateTime
import java.util.UUID
import java.util.concurrent.TimeUnit

/** 回调处理结果：ack 决定是否向渠道回 ACK */
data class NotifyOutcome(val ack: Boolean, val message: String)

data class PayStatusView(
    val orderNo: String,
    val status: Int,
    val channel: String?,
    val payStatus: String?,
    val amount: BigDecimal?
)

@Service
class PaymentService(
    private val channels: List<PayChannel>,
    private val orderPaymentPort: OrderPaymentPort,
    private val paymentRecordMapper: PaymentRecordMapper,
    private val redis: StringRedisTemplate,
    private val cfg: PayConfigStore
) {
    private val log = LoggerFactory.getLogger(javaClass)

    companion object {
        const val STATUS_WAIT_PAY = 10
        const val STATUS_WAIT_SHIP = 20
    }

    private fun route(channel: String): PayChannel =
        channels.firstOrNull { it.code().equals(channel, true) }
            ?: throw PayConfigException("不支持的支付通道: $channel")

    fun listChannels(): List<String> = channels.map { it.code() }

    /** 买家下单：创建支付链接/二维码 */
    fun createPayment(orderNo: String, channel: String, buyerUserId: Long): PrepayResult {
        if (!cfg.globalEnabled()) throw PayConfigException("支付功能未开启")
        val order: PayableOrderInfo = orderPaymentPort.getPayableOrder(orderNo)
            ?: throw PayConfigException("订单不存在或不可支付: $orderNo")
        if (order.buyerUserId != buyerUserId) throw PayConfigException("订单不属于当前用户")
        if (order.status != STATUS_WAIT_PAY) throw PayConfigException("订单当前状态不可支付: status=${order.status}")
        val ch = route(channel)
        if (!ch.available()) throw PayConfigException("支付通道 ${ch.code()} 未开启或凭证不完整")
        return ch.createPayment(order)
    }

    /** 渠道异步回调统一入口 */
    fun handleNotify(channel: String, req: NotifyRequest): NotifyOutcome {
        val ch = route(channel)
        val verified = ch.parseNotify(req)
        if (!verified.success || verified.orderNo.isNullOrBlank() || verified.transactionNo.isNullOrBlank()) {
            return NotifyOutcome(false, "验签失败或非成功交易")
        }
        return reconcile(
            orderNo = verified.orderNo!!,
            channel = channel,
            transactionNo = verified.transactionNo!!,
            amount = verified.amount ?: BigDecimal.ZERO,
            paidAt = verified.paidAt ?: LocalDateTime.now(),
            raw = verified.raw
        )
    }

    /**
     * 幂等确认收款：Redis 锁 + 订单状态校验 + 流水去重。
     * 回调与主动查单共用本方法。
     */
    fun reconcile(
        orderNo: String,
        channel: String,
        transactionNo: String,
        amount: BigDecimal,
        paidAt: LocalDateTime,
        raw: String
    ): NotifyOutcome {
        val lockKey = "lock:pay:notify:$channel:$transactionNo"
        val token = UUID.randomUUID().toString()
        val locked = redis.opsForValue().setIfAbsent(lockKey, token, 30, TimeUnit.SECONDS)
        if (locked != true) {
            // 另一线程正在处理，视为已受理
            return NotifyOutcome(true, "正在处理中")
        }
        try {
            val order = orderPaymentPort.getPayableOrder(orderNo)
                ?: return NotifyOutcome(false, "订单不存在: $orderNo")

            // 流水已成功记录 -> 幂等直接 ACK
            val existing = findRecord(channel, transactionNo)
            if (existing != null && existing.status == PaymentRecordEntity.STATUS_SUCCESS) {
                return NotifyOutcome(true, "已入账，幂等返回")
            }

            if (order.status == STATUS_WAIT_SHIP) {
                // 订单已是待发货，说明此前已确认；幂等补记流水后 ACK
                upsertRecord(orderNo, channel, transactionNo, amount, raw, PaymentRecordEntity.STATUS_SUCCESS)
                return NotifyOutcome(true, "订单已支付，幂等返回")
            }
            if (order.status != STATUS_WAIT_PAY) {
                upsertRecord(orderNo, channel, transactionNo, amount, raw, PaymentRecordEntity.STATUS_FAILED)
                return NotifyOutcome(false, "订单非待支付状态: status=${order.status}")
            }

            // 金额一致性
            if (amount.compareTo(order.payAmount) != 0) {
                upsertRecord(orderNo, channel, transactionNo, amount, raw, PaymentRecordEntity.STATUS_FAILED)
                log.warn("金额不一致 orderNo={} expected={} actual={}", orderNo, order.payAmount, amount)
                return NotifyOutcome(false, "金额不一致")
            }

            val cmd = ConfirmPaymentCommand(
                orderNo = orderNo,
                channel = channel,
                transactionNo = transactionNo,
                amount = amount,
                paidAt = paidAt,
                notifyRaw = raw
            )
            val result = orderPaymentPort.confirmPayment(cmd)
            return when {
                result.success -> {
                    upsertRecord(orderNo, channel, transactionNo, amount, raw, PaymentRecordEntity.STATUS_SUCCESS)
                    NotifyOutcome(true, "收款确认成功")
                }
                result.alreadyPaid -> {
                    upsertRecord(orderNo, channel, transactionNo, amount, raw, PaymentRecordEntity.STATUS_SUCCESS)
                    NotifyOutcome(true, "订单已支付，幂等返回")
                }
                else -> {
                    upsertRecord(orderNo, channel, transactionNo, amount, raw, PaymentRecordEntity.STATUS_FAILED)
                    NotifyOutcome(false, result.message.ifBlank { "确认收款失败" })
                }
            }
        } finally {
            releaseLock(lockKey, token)
        }
    }

    /** 主动查单兜底：遍历可用真实渠道，已支付则走同一幂等对账 */
    fun activeQuery(orderNo: String): NotifyOutcome {
        val order = orderPaymentPort.getPayableOrder(orderNo)
            ?: return NotifyOutcome(false, "订单不存在")
        for (ch in channels) {
            if (!ch.available()) continue
            val q = ch.queryOrder(orderNo) ?: continue
            if (q.paid) {
                return reconcile(
                    orderNo = orderNo,
                    channel = ch.code(),
                    transactionNo = q.transactionNo ?: "QUERY_${System.currentTimeMillis()}",
                    amount = q.amount ?: order.payAmount,
                    paidAt = q.paidAt ?: LocalDateTime.now(),
                    raw = "active-query"
                )
            }
        }
        return NotifyOutcome(false, "渠道侧未查询到支付成功")
    }

    /** 买家轮询：订单状态 + 最近支付流水 */
    fun status(orderNo: String): PayStatusView {
        val order = orderPaymentPort.getOrderByNo(orderNo)
        val rec = paymentRecordMapper.selectOne(
            QueryWrapper<PaymentRecordEntity>().eq("order_no", orderNo)
                .orderByDesc("id").last("limit 1")
        )
        return PayStatusView(
            orderNo = orderNo,
            status = order?.status ?: -1,
            channel = rec?.channel,
            payStatus = rec?.status,
            amount = rec?.amount
        )
    }

    /** dev mock 通道：无凭证演示闭环 */
    fun mockConfirm(orderNo: String, buyerUserId: Long): NotifyOutcome {
        if (!cfg.mockEnabled()) throw PayConfigException("mock 通道未开启")
        val order = orderPaymentPort.getPayableOrder(orderNo)
            ?: throw PayConfigException("订单不存在或不可支付")
        if (order.buyerUserId != buyerUserId) throw PayConfigException("订单不属于当前用户")
        return reconcile(
            orderNo = orderNo,
            channel = "mock",
            transactionNo = "MOCK_${orderNo}_${System.currentTimeMillis()}",
            amount = order.payAmount,
            paidAt = LocalDateTime.now(),
            raw = "mock-confirm"
        )
    }

    private fun findRecord(channel: String, txn: String): PaymentRecordEntity? =
        paymentRecordMapper.selectOne(
            QueryWrapper<PaymentRecordEntity>().eq("channel", channel).eq("transaction_no", txn)
        )

    private fun upsertRecord(
        orderNo: String, channel: String, txn: String,
        amount: BigDecimal, raw: String, status: String
    ) {
        val existing = findRecord(channel, txn)
        if (existing != null) {
            existing.status = status
            existing.notifyRaw = raw
            paymentRecordMapper.updateById(existing)
        } else {
            paymentRecordMapper.insert(
                PaymentRecordEntity(
                    orderNo = orderNo, channel = channel, transactionNo = txn,
                    amount = amount, status = status, notifyRaw = raw
                )
            )
        }
    }

    private fun releaseLock(key: String, token: String) {
        try {
            val script = org.springframework.data.redis.core.script.DefaultRedisScript<Long>(
                "if redis.call('get',KEYS[1])==ARGV[1] then return redis.call('del',KEYS[1]) else return 0 end",
                Long::class.java
            )
            redis.execute(script, listOf(key), token)
        } catch (e: Exception) {
            log.warn("释放支付锁失败 key={}", key, e)
        }
    }
}
