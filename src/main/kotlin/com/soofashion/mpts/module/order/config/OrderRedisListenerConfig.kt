package com.soofashion.mpts.module.order.config

import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.redis.connection.RedisConnectionFactory
import org.springframework.data.redis.listener.RedisMessageListenerContainer
import org.springframework.data.redis.listener.ChannelTopic

/**
 * 订单超时 keyspace 监听容器配置
 *
 * 监听 db10 的过期事件通道 "__keyevent@10__:expired"。
 * 启动时尝试 CONFIG SET notify-keyspace-events Ex（云 Redis 可能拒绝，失败忽略，由定时扫描兜底）。
 */
@Configuration
class OrderRedisListenerConfig(
    private val connectionFactory: RedisConnectionFactory,
    private val orderTimeoutListener: OrderTimeoutListener
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Bean
    fun orderRedisMessageListenerContainer(): RedisMessageListenerContainer {
        // 尝试开启 keyspace 过期通知（失败忽略）
        runCatching {
            connectionFactory.connection.serverCommands()
                .setConfig("notify-keyspace-events", "Ex")
            log.info("已开启 Redis notify-keyspace-events=Ex")
        }.onFailure {
            log.warn("开启 notify-keyspace-events 失败(云Redis可能拒绝)，将由定时扫描兜底：{}", it.message)
        }

        val container = RedisMessageListenerContainer()
        container.setConnectionFactory(connectionFactory)
        // db 固定为 10（见 application.properties spring.data.redis.database=10）
        container.addMessageListener(
            orderTimeoutListener,
            ChannelTopic("__keyevent@10__:expired")
        )
        return container
    }
}
