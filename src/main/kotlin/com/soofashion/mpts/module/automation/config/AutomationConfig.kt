package com.soofashion.mpts.module.automation.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import java.util.concurrent.Executor

@Configuration
class AutomationConfig {

    /** 动态 cron 调度线程池（定时任务在运行时注册/取消） */
    @Bean("automationTaskScheduler")
    fun automationTaskScheduler(): ThreadPoolTaskScheduler {
        val scheduler = ThreadPoolTaskScheduler()
        scheduler.poolSize = 4
        scheduler.setThreadNamePrefix("automation-schedule-")
        scheduler.setErrorHandler { throwable ->
            org.slf4j.LoggerFactory.getLogger(AutomationConfig::class.java)
                .error("自动化定时任务执行异常", throwable)
        }
        scheduler.setWaitForTasksToCompleteOnShutdown(false)
        scheduler.initialize()
        return scheduler
    }

    @Bean("automationExecutor")
    fun automationExecutor(): Executor {
        val executor = ThreadPoolTaskExecutor()
        executor.corePoolSize = 2
        executor.maxPoolSize = 4
        executor.queueCapacity = 200
        executor.setThreadNamePrefix("automation-run-")
        executor.initialize()
        return executor
    }
}
