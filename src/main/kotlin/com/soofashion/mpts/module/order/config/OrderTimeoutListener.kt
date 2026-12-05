package com.soofashion.mpts.module.order.config

import com.soofashion.mpts.module.order.constant.OrderConstants
import com.soofashion.mpts.module.order.service.OrderCoreService
import org.slf4j.LoggerFactory
import org.springframework.data.redis.connection.Message
import org.springframework.data.redis.connection.MessageListener
import org.springframework.stereotype.Component

/**
 * Redis keyspace 过期监听器：监听 db10 的 key 过期事件。
 *
 * 下单时写入 order:timeout:{orderNo}（TTL=超时时长），key 过期即触发超时自动取消。
 */
@Component
class OrderTimeoutListener(
    private val orderCoreService: OrderCoreService
) : MessageListener {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun onMessage(message: Message, pattern: ByteArray?) {
        val key = message.toString()
        if (!key.startsWith(OrderConstants.TIMEOUT_PREFIX)) return
        val orderNo = key.removePrefix(OrderConstants.TIMEOUT_PREFIX)
        if (orderNo.isBlank()) return
        log.info("收到订单过期 key 通知，触发超时取消：{}", orderNo)
        runCatching { orderCoreService.autoCancel(orderNo) }
            .onFailure { log.warn("超时取消失败：{}，{}", orderNo, it.message) }
    }
}
