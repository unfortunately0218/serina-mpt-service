package com.soofashion.mpts.module.order.service

import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.core.script.DefaultRedisScript
import org.springframework.stereotype.Component
import java.time.Duration
import java.util.UUID

/**
 * Redis 分布式锁（自行实现，不引 Redisson）
 *
 * - 加锁：StringRedisTemplate.opsForValue().setIfAbsent(key, token, timeout)
 * - 释放：Lua 脚本"值匹配才删除"，避免误删别人的锁
 */
@Component
class RedisLockService(
    private val stringRedisTemplate: StringRedisTemplate
) {

    private val releaseScript = DefaultRedisScript<Long>().apply {
        setScriptText(
            """
            if redis.call('get', KEYS[1]) == ARGV[1] then
                return redis.call('del', KEYS[1])
            else
                return 0
            end
            """.trimIndent()
        )
        resultType = Long::class.java
    }

    /**
     * 加锁（自旋等待）。返回 token；加锁失败抛异常。
     *
     * @param key          锁 key
     * @param expireMillis 锁持有超时(毫秒)，防止进程崩溃死锁
     * @param waitMillis   最大等待(毫秒)
     */
    fun lock(key: String, expireMillis: Long = 10_000L, waitMillis: Long = 3_000L): String {
        val token = UUID.randomUUID().toString()
        val deadline = System.currentTimeMillis() + waitMillis
        while (true) {
            val ok = stringRedisTemplate.opsForValue()
                .setIfAbsent(key, token, Duration.ofMillis(expireMillis))
            if (ok == true) return token
            if (System.currentTimeMillis() > deadline) {
                throw IllegalStateException("系统繁忙，请稍后重试：获取锁失败 $key")
            }
            Thread.sleep(50)
        }
    }

    /**
     * 释放锁（值匹配才删）。
     */
    fun unlock(key: String, token: String) {
        runCatching {
            stringRedisTemplate.execute(releaseScript, listOf(key), token)
        }
    }

    /**
     * 在持有多把锁的上下文里执行动作（按获取顺序加锁，finally 逆序释放）。
     */
    fun <T> withLocks(keys: List<String>, expireMillis: Long = 10_000L, action: () -> T): T {
        val acquired = LinkedHashMap<String, String>()
        try {
            for (k in keys.distinct()) {
                acquired[k] = lock(k, expireMillis)
            }
            return action()
        } finally {
            acquired.entries.reversed().forEach { (k, token) -> unlock(k, token) }
        }
    }
}
