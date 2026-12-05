package com.soofashion.mpts.module.payment.channel

import com.soofashion.mpts.module.order.service.PayableOrderInfo
import com.soofashion.mpts.module.payment.config.PayConfigStore
import org.springframework.stereotype.Component

/**
 * dev 演示用 mock 支付通道（严禁用于正式环境）。
 * 仅当 pay.mock.enabled=true 时可用；确认收款走与真实通道完全一致的
 * OrderPaymentPort.confirmPayment 幂等链路。
 */
@Component
class MockChannel(
    private val cfg: PayConfigStore
) : PayChannel {

    override fun code(): String = "mock"

    override fun available(): Boolean = cfg.mockEnabled()

    override fun createPayment(order: PayableOrderInfo): PrepayResult {
        if (!available()) throw PayConfigException("mock 通道未开启")
        return PrepayResult(
            channel = code(),
            payType = "QR",
            codeUrl = "mock://pay/${order.orderNo}",
            orderNo = order.orderNo,
            amount = order.payAmount
        )
    }

    override fun parseNotify(req: NotifyRequest): VerifiedNotify {
        // mock 无渠道回调，由 /api/pay/mock/confirm 主动触发
        return VerifiedNotify(false, raw = "")
    }

    override fun queryOrder(orderNo: String): ChannelQueryResult? = null
}
