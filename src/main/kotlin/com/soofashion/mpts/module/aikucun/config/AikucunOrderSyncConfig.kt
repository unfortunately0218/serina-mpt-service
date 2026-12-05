package com.soofashion.mpts.module.aikucun.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import java.util.concurrent.Executor

/**
 * 爱库存订单同步线程池：定时同步与手动同步串行执行，避免并发拉单。
 */
@Configuration
@EnableScheduling
class AikucunOrderSyncConfig {

    @Bean("aikucunOrderSyncExecutor")
    fun aikucunOrderSyncExecutor(): Executor {
        val executor = ThreadPoolTaskExecutor()
        executor.corePoolSize = 1
        executor.maxPoolSize = 1
        executor.queueCapacity = 5
        executor.setThreadNamePrefix("aikucun-order-sync-")
        executor.setWaitForTasksToCompleteOnShutdown(true)
        executor.setAwaitTerminationSeconds(30)
        executor.initialize()
        return executor
    }
}
