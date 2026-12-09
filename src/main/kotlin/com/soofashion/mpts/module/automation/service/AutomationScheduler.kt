package com.soofashion.mpts.module.automation.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.fasterxml.jackson.databind.ObjectMapper
import com.soofashion.mpts.module.automation.dao.AutomationScheduleMapper
import com.soofashion.mpts.module.automation.dao.AutomationScriptMapper
import com.soofashion.mpts.module.automation.entity.AutomationScheduleEntity
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.scheduling.TaskScheduler
import org.springframework.scheduling.support.CronTrigger
import org.springframework.stereotype.Service
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledFuture

/**
 * 动态 cron 调度：任务增删改/启停时注册或取消，应用启动时恢复所有启用任务。
 */
@Service
class AutomationScheduler(
    private val scheduleMapper: AutomationScheduleMapper,
    private val scriptMapper: AutomationScriptMapper,
    private val runService: AutomationRunService,
    private val objectMapper: ObjectMapper,
    @Qualifier("automationTaskScheduler") private val scheduler: TaskScheduler
) {
    private val log = LoggerFactory.getLogger(AutomationScheduler::class.java)
    private val futures = ConcurrentHashMap<Long, ScheduledFuture<*>>()

    @EventListener(ApplicationReadyEvent::class)
    fun restoreOnStartup() {
        val enabled = scheduleMapper.selectList(
            QueryWrapper<AutomationScheduleEntity>().eq("enabled", 1)
        )
        enabled.forEach { runCatching { register(it) }.onFailure { e ->
            log.warn("恢复自动化定时任务 {} 失败：{}", it.name, e.message)
        } }
        if (enabled.isNotEmpty()) {
            log.info("已恢复 ${enabled.size} 个自动化定时任务")
        }
    }

    fun register(schedule: AutomationScheduleEntity) {
        val id = schedule.id ?: return
        unregister(id)
        if (schedule.enabled != 1) return
        val future = scheduler.schedule({ fire(id) }, CronTrigger(schedule.cron))
        if (future != null) futures[id] = future
    }

    fun unregister(scheduleId: Long) {
        futures.remove(scheduleId)?.cancel(false)
    }

    private fun fire(scheduleId: Long) {
        val schedule = scheduleMapper.selectById(scheduleId) ?: return
        if (schedule.enabled != 1) return
        val script = scriptMapper.selectById(schedule.scriptId) ?: run {
            log.warn("自动化定时任务 {} 引用的脚本 {} 不存在，跳过", schedule.name, schedule.scriptId)
            return
        }
        val inputs = runCatching {
            if (schedule.paramsJson.isNullOrBlank()) emptyMap()
            else {
                @Suppress("UNCHECKED_CAST")
                objectMapper.readValue(schedule.paramsJson, Map::class.java) as Map<String, Any?>
            }
        }.getOrDefault(emptyMap())
        runCatching { runService.trigger(script, "SCHEDULE", inputs, schedule.id, executedBy = schedule.owner) }
            .onFailure { log.error("触发自动化定时任务 {} 失败", schedule.name, it) }
    }
}
