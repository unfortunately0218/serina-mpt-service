package com.soofashion.mpts.common.mq

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.soofashion.mpts.module.product.dao.ImportTaskMapper
import com.soofashion.mpts.module.product.entity.ImportTaskEntity
import com.soofashion.mpts.module.product.support.TempFileMultipartFile
import com.soofashion.mpts.module.storage.service.FileStorageService
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Component
import org.springframework.web.multipart.MultipartFile
import tools.jackson.databind.ObjectMapper
import java.util.concurrent.Executor

/**
 * 通用异步导入 worker
 *
 * 按 import_task.task_type 找到对应的 [AsyncImportRunner] 执行解析，
 * 结果写回 result_json（成功）或 error_message（异常）。
 * 任务参数（提交人、文件 key 列表、附加参数）持久化在 import_task.payload_json，
 * 队列消息只作为触发信号，重复消费也不会丢参数。
 */
@Component
class GenericImportJobHandler(
    runners: List<AsyncImportRunner>,
    private val importTaskMapper: ImportTaskMapper,
    private val fileStorageService: FileStorageService,
    private val objectMapper: ObjectMapper,
    @Qualifier("importTaskExecutor") private val fallbackExecutor: Executor
) : TaskJobHandler {

    private val log = LoggerFactory.getLogger(GenericImportJobHandler::class.java)

    private val runnerMap: Map<String, AsyncImportRunner> = runners.associateBy { it.taskType() }

    override fun jobTypes(): List<String> = runnerMap.keys.map { AsyncImportTypes.jobTypeOf(it) }

    override fun handle(job: TaskJob) {
        job.taskId?.let { execute(it) }
    }

    /** 队列不可用时的本地降级执行（仍在独立线程，不阻塞 HTTP 线程） */
    fun executeAsync(taskId: Long) {
        runCatching { fallbackExecutor.execute { runCatching { execute(taskId) }.onFailure { log.error("降级执行失败 taskId={}", taskId, it) } } }
            .onFailure { log.error("导入任务 {} 降级执行提交失败", taskId, it) }
    }

    fun execute(taskId: Long) {
        val task = importTaskMapper.selectById(taskId) ?: return
        val started = System.currentTimeMillis()
        updateStatus(taskId, "PROCESSING")
        var files: Map<String, MultipartFile> = emptyMap()
        try {
            val runner = runnerMap[task.taskType]
                ?: error("没有匹配的导入执行器：${task.taskType}")
            val payload = parsePayload(task)
            files = loadFiles(payload.files)

            val result = runner.run(files, payload.operator, payload.extra)
            val json = objectMapper.writeValueAsString(result)
            importTaskMapper.update(
                null,
                UpdateWrapper<ImportTaskEntity>().eq("id", taskId)
                    .set("status", "COMPLETED")
                    .set("result_json", json)
                    .set("error_message", null)
            )
            log.info(
                "导入任务执行完成：id={} type={} 耗时={}ms",
                taskId, task.taskType, System.currentTimeMillis() - started
            )
        } catch (e: Exception) {
            log.error("导入任务 {}（{}）执行失败", taskId, task.taskType, e)
            importTaskMapper.update(
                null,
                UpdateWrapper<ImportTaskEntity>().eq("id", taskId)
                    .set("status", "FAILED")
                    .set("error_message", (e.message ?: "未知错误").take(500))
            )
        } finally {
            files.values.forEach { file -> (file as? AutoCloseable)?.let { runCatching { it.close() } } }
        }
    }

    private data class Payload(
        val operator: String,
        val files: Map<String, String>,
        val extra: Map<String, Any?>
    )

    @Suppress("UNCHECKED_CAST")
    private fun parsePayload(task: ImportTaskEntity): Payload {
        val raw = task.payloadJson?.takeIf { it.isNotBlank() }
        val map: Map<String, Any?> = if (raw == null) {
            emptyMap()
        } else {
            runCatching { objectMapper.readValue(raw, Map::class.java) as Map<String, Any?> }.getOrDefault(emptyMap())
        }
        val operator = map["operator"]?.toString()?.takeIf { it.isNotBlank() } ?: task.createdBy.orEmpty()
        val files = linkedMapOf<String, String>()
        (map["files"] as? Map<*, *>)?.forEach { (k, v) ->
            val key = v?.toString().orEmpty()
            if (k != null && key.isNotBlank()) files[k.toString()] = key
        }
        if (files.isEmpty()) files["file"] = task.storageKey
        val extra = linkedMapOf<String, Any?>()
        (map["extra"] as? Map<*, *>)?.forEach { (k, v) -> if (k != null) extra[k.toString()] = v }
        return Payload(operator, files, extra)
    }

    /**
     * 存储对象落临时文件后再交给执行器，避免整份文件读进堆。
     * 临时文件由 [execute] 的 finally 统一清理。
     */
    private fun loadFiles(keys: Map<String, String>): Map<String, MultipartFile> =
        keys.mapValues { (_, key) ->
            val name = TempFileMultipartFile.fileNameOf(key)
            val suffix = "." + key.substringAfterLast('.', "tmp").take(8)
            TempFileMultipartFile.of(fileStorageService.open(key), name, suffix)
        }

    private fun updateStatus(taskId: Long, status: String) {
        importTaskMapper.update(
            null,
            UpdateWrapper<ImportTaskEntity>().eq("id", taskId).set("status", status)
        )
    }
}
