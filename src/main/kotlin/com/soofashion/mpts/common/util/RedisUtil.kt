package com.soofashion.mpts.common.util

import org.springframework.data.redis.core.RedisTemplate
import org.springframework.stereotype.Component
import java.util.concurrent.TimeUnit

@Component
class RedisUtil(private val redisTemplate: RedisTemplate<String, Any>) {

    fun set(key: String, value: Any, expire: Long, unit: TimeUnit) {
        redisTemplate.opsForValue().set(key, value, expire, unit)
    }

    fun set(key: String, value: Any) {
        redisTemplate.opsForValue().set(key, value)
    }

    fun get(key: String): Any? {
        return redisTemplate.opsForValue().get(key)
    }

    fun delete(key: String) {
        redisTemplate.delete(key)
    }

    fun hasKey(key: String): Boolean {
        return redisTemplate.hasKey(key) ?: false
    }
}