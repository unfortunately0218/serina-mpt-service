package com.soofashion.mpts.module.order.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.soofashion.mpts.module.order.constant.OrderConstants
import com.soofashion.mpts.module.order.dao.BizOrderMapper
import com.soofashion.mpts.module.order.entity.BizOrderEntity
import com.soofashion.mpts.module.system.service.SysConfigService
import org.slf4j.LoggerFactory
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDateTime

/**
 * [OrderPaymentPort] 实现：供 payment 模块调用的支付对接端口。
 *
 * confirmPayment 在订单锁内原子完成：校验存在/状态=10/金额一致，条件更新 10->20；
 * 已是 20 返回 alreadyPaid=true（幂等）；金额不一致返回失败、不跳转。
 */
@Service
class OrderPaymentPortImpl(
    private val orderMapper: BizOrderMapper,
    private val redisLockService: RedisLockService,
    private val stringRedisTemplate: StringRedisTemplate,
    private val sysConfigService: SysConfigService,
    txManager: PlatformTransactionManager
) : OrderPaymentPort {
    private val log = LoggerFactory.getLogger(javaClass)
    private val tx = TransactionTemplate(txManager)

    override fun getPayableOrder(orderNo: String): PayableOrderInfo? {
        val order = loadOrder(orderNo) ?: return null
        // 仅待支付订单可支付
        if (order.status != OrderConstants.STATUS_PENDING_PAY) return null
        return toInfo(order)
    }

    override fun getOrderByNo(orderNo: String): PayableOrderInfo? =
        loadOrder(orderNo)?.let { toInfo(it) }

    private fun loadOrder(orderNo: String): BizOrderEntity? =
        orderMapper.selectOne(QueryWrapper<BizOrderEntity>().eq("order_no", orderNo))

    private fun toInfo(order: BizOrderEntity): PayableOrderInfo {
        val timeoutMinutes = sysConfigService.getLong(
            OrderConstants.CONFIG_PAY_TIMEOUT_MINUTES,
            OrderConstants.DEFAULT_TIMEOUT_MINUTES
        )
        val createTime = order.createTime ?: LocalDateTime.now()
        return PayableOrderInfo(
            orderNo = order.orderNo,
            buyerUserId = order.buyerUserId,
            status = order.status,
            payAmount = order.payAmount,
            subject = "MPT订单 ${order.orderNo}",
            createTime = createTime,
            expireTime = createTime.plusMinutes(timeoutMinutes)
        )
    }

    override fun confirmPayment(command: ConfirmPaymentCommand): ConfirmPaymentResult {
        val key = OrderConstants.LOCK_ORDER_PREFIX + command.orderNo
        return redisLockService.withLocks(listOf(key)) {
            tx.execute {
                val order = orderMapper.selectOne(
                    QueryWrapper<BizOrderEntity>().eq("order_no", command.orderNo)
                )
                    ?: return@execute ConfirmPaymentResult(
                        success = false, alreadyPaid = false,
                        status = -1, message = "订单不存在：${command.orderNo}"
                    )

                // 幂等：已是待发货(已付)
                if (order.status == OrderConstants.STATUS_PENDING_SHIP) {
                    return@execute ConfirmPaymentResult(
                        success = true, alreadyPaid = true,
                        status = order.status, message = "订单已支付"
                    )
                }
                // 非待支付状态不允许支付
                if (order.status != OrderConstants.STATUS_PENDING_PAY) {
                    return@execute ConfirmPaymentResult(
                        success = false, alreadyPaid = false,
                        status = order.status, message = "订单当前状态不可支付：status=${order.status}"
                    )
                }
                // 金额校验（不一致返回失败、不跳转）
                if (command.amount.compareTo(order.payAmount) != 0) {
                    log.warn("支付金额不一致：orderNo={} expect={} actual={}",
                        command.orderNo, order.payAmount, command.amount)
                    return@execute ConfirmPaymentResult(
                        success = false, alreadyPaid = false,
                        status = order.status,
                        message = "支付金额与应付金额不一致"
                    )
                }

                val rows = orderMapper.update(
                    null,
                    UpdateWrapper<BizOrderEntity>()
                        .eq("order_no", command.orderNo)
                        .eq("status", OrderConstants.STATUS_PENDING_PAY)
                        .set("status", OrderConstants.STATUS_PENDING_SHIP)
                        .set("pay_channel", command.channel)
                        .set("pay_transaction_no", command.transactionNo)
                        .set("pay_time", command.paidAt)
                )
                if (rows == 0) {
                    // 并发下状态已被改变
                    val latest = orderMapper.selectById(order.id)
                    return@execute ConfirmPaymentResult(
                        success = false, alreadyPaid = latest?.status == OrderConstants.STATUS_PENDING_SHIP,
                        status = latest?.status ?: order.status,
                        message = "支付确认冲突，请稍后重试"
                    )
                }
                // 支付成功后清理超时 key
                stringRedisTemplate.delete(OrderConstants.TIMEOUT_PREFIX + command.orderNo)

                ConfirmPaymentResult(
                    success = true, alreadyPaid = false,
                    status = OrderConstants.STATUS_PENDING_SHIP, message = "支付成功"
                )
            }!!
        }
    }
}
