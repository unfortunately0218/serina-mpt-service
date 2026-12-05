package com.soofashion.mpts.module.order.service

import com.soofashion.mpts.module.order.constant.OrderConstants
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * 订单号生成器
 *
 * 规则：MP + yyyyMMddHHmmss + 按日 Redis 原子自增序列(补零)。
 * 全局唯一最终由 biz_order.uk_order_no 唯一索引兜底（冲突时由上层重试）。
 */
@Component
class OrderNoGenerator(
    private val stringRedisTemplate: StringRedisTemplate
) {
    private val dayFmt = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val timeFmt = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")

    fun next(): String {
        val now = LocalDateTime.now()
        // 按日序列：当日第一个订单为 1，补 4 位（超过则自然变长）
        val seqKey = OrderConstants.SEQ_PREFIX + now.format(dayFmt)
        val seq = stringRedisTemplate.opsForValue().increment(seqKey) ?: 1L
        // 当日序列 key 过期，避免长期残留
        stringRedisTemplate.expire(seqKey, java.time.Duration.ofDays(2))
        val seqStr = seq.toString().padStart(4, '0')
        return "MP" + now.format(timeFmt) + seqStr
    }
}
