package com.soofashion.mpts.module.automation.service

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.fasterxml.jackson.databind.ObjectMapper
import com.soofashion.mpts.module.automation.dao.AutomationRunLogMapper
import com.soofashion.mpts.module.automation.dao.AutomationScheduleMapper
import com.soofashion.mpts.module.automation.dao.AutomationScriptMapper
import com.soofashion.mpts.module.automation.entity.AutomationRunLogEntity
import com.soofashion.mpts.module.automation.entity.AutomationScriptEntity
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import java.time.LocalDateTime
import java.util.concurrent.Executor

/**
 * 自动化执行入口：先落 RUNNING 记录，再异步执行，结束后回写结果。
 * 定时任务与手动执行共用同一套日志，定时触发时同步回写任务最近状态。
 */
@Service
class AutomationRunService(
    private val scriptMapper: AutomationScriptMapper,
    private val scheduleMapper: AutomationScheduleMapper,
    private val runLogMapper: AutomationRunLogMapper,
    private val flowRunner: AutomationFlowRunner,
    private val jsEngine: AutomationJsEngine,
    private val objectMapper: ObjectMapper,
    @Qualifier("automationExecutor") private val executor: Executor
) {
    private val log = LoggerFactory.getLogger(AutomationRunService::class.java)

    /**
     * 触发执行并返回运行记录ID，前端可轮询记录详情查看结果。
     * executedBy 为本次执行的操作人：手动执行取当前登录用户，定时触发取任务所属用户，
     * 运行记录归属该用户，保证「运行人」与记录可见性和实际操作人一致。
     */
    fun trigger(
        script: AutomationScriptEntity,
        triggerType: String,
        inputs: Map<String, Any?>,
        scheduleId: Long? = null,
        executedBy: String = script.owner
    ): Long {
        val now = LocalDateTime.now()
        val entity = AutomationRunLogEntity(
            scriptId = script.id ?: throw IllegalArgumentException("脚本ID为空"),
            scriptName = script.name,
            scheduleId = scheduleId,
            owner = executedBy,
            triggerType = triggerType,
            status = "RUNNING",
            inputJson = truncate(runCatching { objectMapper.writeValueAsString(inputs) }.getOrDefault("{}")),
            startedAt = now
        )
        runLogMapper.insert(entity)
        val logId = entity.id!!
        executor.execute {
            try {
                executeLog(logId)
            } catch (e: Exception) {
                log.error("自动化运行记录 {} 执行异常", logId, e)
            }
        }
        return logId
    }

    fun executeLog(logId: Long) {
        val record = runLogMapper.selectById(logId) ?: return
        val startedMillis = System.currentTimeMillis()
        try {
            val script = scriptMapper.selectById(record.scriptId)
                ?: throw IllegalStateException("脚本不存在或已删除")
            val inputs = parseInputs(record.inputJson)
            val output: Any? = if (script.scriptType == "JS") {
                val exec = jsEngine.evaluate(script.jsCode ?: "", inputs, timeoutMs = 10_000)
                mapOf("result" to exec.result, "logs" to exec.logs)
            } else {
                flowRunner.run(script.flowJson, inputs)
            }
            val outputJson = serializeOutput(output)
            val finished = LocalDateTime.now()
            runLogMapper.update(
                null,
                UpdateWrapper<AutomationRunLogEntity>().eq("id", logId)
                    .set("status", "SUCCESS")
                    .set("output_json", outputJson)
                    .set("finished_at", finished)
                    .set("duration_ms", System.currentTimeMillis() - startedMillis)
            )
            updateSchedule(record.scheduleId, "SUCCESS", null)
        } catch (e: Exception) {
            log.warn("自动化运行记录 {} 执行失败：{}", logId, e.message)
            val error = truncate(e.message ?: e.javaClass.simpleName, 900)
            runLogMapper.update(
                null,
                UpdateWrapper<AutomationRunLogEntity>().eq("id", logId)
                    .set("status", "FAILED")
                    .set("error_message", error)
                    .set("finished_at", LocalDateTime.now())
                    .set("duration_ms", System.currentTimeMillis() - startedMillis)
            )
            updateSchedule(record.scheduleId, "FAILED", error)
        }
    }

    private fun updateSchedule(scheduleId: Long?, status: String, error: String?) {
        if (scheduleId == null) return
        runCatching {
            scheduleMapper.update(
                null,
                UpdateWrapper<com.soofashion.mpts.module.automation.entity.AutomationScheduleEntity>()
                    .eq("id", scheduleId)
                    .set("last_run_at", LocalDateTime.now())
                    .set("last_status", status)
                    .set("last_error", error)
            )
        }
    }

    private fun parseInputs(json: String?): Map<String, Any?> {
        if (json.isNullOrBlank()) return emptyMap()
        return runCatching {
            @Suppress("UNCHECKED_CAST")
            objectMapper.readValue(json, Map::class.java) as Map<String, Any?>
        }.getOrDefault(emptyMap())
    }

    private fun truncate(value: String, max: Int = 100_000): String =
        if (value.length <= max) value else value.take(max) + "…(已截断)"

    /**
     * 输出结果超过 100k 时不能直接截断字符串，否则 JSON 非法、前端无法解析。
     * 这里把超长集合裁剪到前 100 条，并在顶层标记 truncated。
     */
    private fun serializeOutput(output: Any?): String {
        val json = runCatching { objectMapper.writeValueAsString(output) }.getOrDefault("null")
        if (json.length <= MAX_OUTPUT) return json
        val compacted = compactCollections(output)
        val result = if (compacted is Map<*, *>) {
            compacted.entries.associate { it.key to it.value } + ("truncated" to true)
        } else {
            mapOf("truncated" to true, "output" to compacted)
        }
        val compactJson = runCatching { objectMapper.writeValueAsString(result) }.getOrDefault("{\"truncated\":true}")
        return if (compactJson.length <= MAX_OUTPUT) compactJson else truncate(compactJson)
    }

    private fun compactCollections(value: Any?): Any? = when (value) {
        is Map<*, *> -> value.entries.associate { it.key to compactCollections(it.value) }
        is Collection<*> -> value.take(100).map { compactCollections(it) }
        is Array<*> -> value.take(100).map { compactCollections(it) }
        else -> value
    }

    private companion object {
        const val MAX_OUTPUT = 100_000
    }
}
