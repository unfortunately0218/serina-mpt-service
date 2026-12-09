package com.soofashion.mpts.module.automation.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.fasterxml.jackson.databind.ObjectMapper
import com.soofashion.mpts.module.automation.dao.AutomationScheduleMapper
import com.soofashion.mpts.module.automation.dao.AutomationScriptMapper
import com.soofashion.mpts.module.automation.dto.AutomationScheduleItem
import com.soofashion.mpts.module.automation.dto.AutomationScheduleSaveRequest
import com.soofashion.mpts.module.automation.entity.AutomationScheduleEntity
import org.springframework.scheduling.support.CronExpression
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

@Service
class AutomationScheduleService(
    private val scheduleMapper: AutomationScheduleMapper,
    private val scriptMapper: AutomationScriptMapper,
    private val runService: AutomationRunService,
    private val scheduler: AutomationScheduler,
    private val objectMapper: ObjectMapper
) {

    fun listMine(owner: String): List<AutomationScheduleItem> {
        val schedules = scheduleMapper.selectList(
            QueryWrapper<AutomationScheduleEntity>()
                .eq("owner", owner)
                .orderByDesc("id")
        )
        val scriptIds = schedules.map { it.scriptId }.distinct()
        val names = if (scriptIds.isEmpty()) emptyMap()
        else scriptMapper.selectBatchIds(scriptIds).associate { it.id!! to it.name }
        return schedules.map { it.toItem(names[it.scriptId]) }
    }

    @Transactional
    fun create(request: AutomationScheduleSaveRequest, user: String): Long {
        require(request.name.isNotBlank()) { "任务名称不能为空" }
        val script = scriptMapper.selectById(request.scriptId)
            ?: throw IllegalArgumentException("脚本不存在")
        require(script.owner == user) { "只能用自己的脚本创建任务" }
        val cron = normalizeCron(request.cron)
        val entity = AutomationScheduleEntity(
            name = request.name.trim(),
            scriptId = request.scriptId,
            owner = user,
            cron = cron,
            enabled = if (request.enabled == 0) 0 else 1,
            paramsJson = request.paramsJson,
            createTime = LocalDateTime.now(),
            updateTime = LocalDateTime.now()
        )
        scheduleMapper.insert(entity)
        scheduler.register(entity)
        return entity.id!!
    }

    @Transactional
    fun update(id: Long, request: AutomationScheduleSaveRequest, user: String): Boolean {
        val entity = scheduleMapper.selectById(id) ?: throw IllegalArgumentException("任务不存在")
        require(entity.owner == user) { "只能修改自己的定时任务" }
        val script = scriptMapper.selectById(request.scriptId)
            ?: throw IllegalArgumentException("脚本不存在")
        require(script.owner == user) { "只能用自己的脚本" }
        val updated = entity.copy(
            name = request.name.trim(),
            scriptId = request.scriptId,
            cron = normalizeCron(request.cron),
            enabled = if (request.enabled == 0) 0 else 1,
            paramsJson = request.paramsJson,
            updateTime = LocalDateTime.now()
        )
        scheduleMapper.updateById(updated)
        scheduler.register(updated)
        return true
    }

    @Transactional
    fun delete(id: Long, user: String): Boolean {
        val entity = scheduleMapper.selectById(id) ?: return false
        require(entity.owner == user) { "只能删除自己的定时任务" }
        scheduler.unregister(id)
        scheduleMapper.deleteById(id)
        return true
    }

    fun toggle(id: Long, enabled: Boolean, user: String): Boolean {
        val entity = scheduleMapper.selectById(id) ?: throw IllegalArgumentException("任务不存在")
        require(entity.owner == user) { "只能操作自己的定时任务" }
        val updated = entity.copy(enabled = if (enabled) 1 else 0, updateTime = LocalDateTime.now())
        scheduleMapper.updateById(updated)
        scheduler.register(updated)
        return true
    }

    fun runNow(id: Long, user: String): Long {
        val entity = scheduleMapper.selectById(id) ?: throw IllegalArgumentException("任务不存在")
        require(entity.owner == user) { "只能执行自己的定时任务" }
        val script = scriptMapper.selectById(entity.scriptId)
            ?: throw IllegalArgumentException("任务关联的脚本不存在")
        val inputs = runCatching {
            if (entity.paramsJson.isNullOrBlank()) emptyMap()
            else {
                @Suppress("UNCHECKED_CAST")
                objectMapper.readValue(entity.paramsJson, Map::class.java) as Map<String, Any?>
            }
        }.getOrDefault(emptyMap())
        return runService.trigger(script, "MANUAL", inputs, id, executedBy = user)
    }

    fun nextTimes(cron: String, count: Int = 5): List<LocalDateTime> {
        val expression = CronExpression.parse(normalizeCron(cron))
        val result = mutableListOf<LocalDateTime>()
        var cursor = LocalDateTime.now()
        repeat(count.coerceIn(1, 10)) {
            val next = expression.next(cursor) ?: return result
            result += next
            cursor = next
        }
        return result
    }

    /** 兼容 5 段 cron（分 时 日 月 周），统一补秒位 */
    fun normalizeCron(raw: String): String {
        val parts = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        require(parts.size == 5 || parts.size == 6) { "cron 需为 5 段或 6 段（秒 分 时 日 月 周）" }
        val normalized = if (parts.size == 5) "0 ${parts.joinToString(" ")}" else parts.joinToString(" ")
        runCatching { CronExpression.parse(normalized) }
            .onFailure { throw IllegalArgumentException("cron 表达式无效：${it.message}") }
        return normalized
    }

    private fun AutomationScheduleEntity.toItem(scriptName: String?): AutomationScheduleItem {
        val nextRun = runCatching {
            if (enabled == 1) CronExpression.parse(cron).next(LocalDateTime.now()) else null
        }.getOrNull()
        return AutomationScheduleItem(
            id = id,
            name = name,
            scriptId = scriptId,
            scriptName = scriptName ?: "(脚本已删除)",
            cron = cron,
            enabled = enabled,
            paramsJson = paramsJson,
            lastRunAt = lastRunAt,
            lastStatus = lastStatus,
            lastError = lastError,
            nextRunAt = nextRun,
            createTime = createTime
        )
    }
}
