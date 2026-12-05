package com.soofashion.mpts.common.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.redis.connection.RedisConnectionFactory
import org.springframework.data.redis.core.RedisTemplate
import org.springframework.data.redis.serializer.JdkSerializationRedisSerializer
import org.springframework.data.redis.serializer.StringRedisSerializer

@Configuration
class RedisConfig {

    @Bean
    fun redisTemplate(factory: RedisConnectionFactory): RedisTemplate<String, Any> {
        val redisTemplate = RedisTemplate<String, Any>()
        redisTemplate.connectionFactory = factory

        // Key 序列化：String（官方标准）
        val stringSerializer = StringRedisSerializer()

        // Value 序列化：Spring Boot 4 官方推荐，无废弃，自带可用
        val jdkSerializer = JdkSerializationRedisSerializer()

        // 配置序列化方式
        redisTemplate.keySerializer = stringSerializer
        redisTemplate.hashKeySerializer = stringSerializer
        redisTemplate.valueSerializer = jdkSerializer
        redisTemplate.hashValueSerializer = jdkSerializer

        redisTemplate.afterPropertiesSet()
        return redisTemplate
    }
}