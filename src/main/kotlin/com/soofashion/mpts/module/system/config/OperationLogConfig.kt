package com.soofashion.mpts.module.system.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import java.util.concurrent.Executor
import java.util.concurrent.ThreadPoolExecutor

@Configuration
class OperationLogConfig {

    @Bean("operationLogExecutor")
    fun operationLogExecutor(): Executor {
        val executor = ThreadPoolTaskExecutor()
        executor.corePoolSize = 1
        executor.maxPoolSize = 2
        executor.queueCapacity = 2000
        executor.setThreadNamePrefix("operation-log-")
        // 日志属于旁路能力，队列满时丢弃最旧任务，绝不阻塞业务线程
        executor.setRejectedExecutionHandler(ThreadPoolExecutor.DiscardOldestPolicy())
        executor.initialize()
        return executor
    }
}
