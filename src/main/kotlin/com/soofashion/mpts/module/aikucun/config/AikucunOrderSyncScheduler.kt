package com.soofashion.mpts.module.aikucun.config

import com.soofashion.mpts.module.aikucun.service.AikucunOrderSyncService
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 爱库存订单定时同步：启动 30 秒后首次触发，之后每 10 分钟一次。
 *
 * 首次（Redis 无游标）回拉最近 30 天，后续按 Redis 游标增量拉取更新时间。
 * 定时器只负责投递任务，实际拉单在独立线程池执行，不阻塞其它订单定时任务。
 */
@Component
class AikucunOrderSyncScheduler(
    private val syncService: AikucunOrderSyncService
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(
        fixedDelayString = "\${aikucun.order.sync.interval-ms:600000}",
        initialDelayString = "\${aikucun.order.sync.initial-delay-ms:30000}"
    )
    fun scheduledSync() {
        if (!syncService.isConfigured()) return
        val result = syncService.trigger("schedule")
        if (result.started) {
            log.info("爱库存订单定时同步已触发")
        } else {
            log.debug("爱库存订单定时同步跳过：{}", result.message)
        }
    }
}
