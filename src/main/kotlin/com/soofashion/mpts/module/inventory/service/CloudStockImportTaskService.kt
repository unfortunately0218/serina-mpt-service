package com.soofashion.mpts.module.inventory.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.soofashion.mpts.common.mq.TaskJob
import com.soofashion.mpts.common.mq.TaskJobTypes
import com.soofashion.mpts.common.mq.TaskQueue
import com.soofashion.mpts.module.inventory.dto.CloudStockImportResult
import com.soofashion.mpts.module.inventory.dto.ImportTaskView
import com.soofashion.mpts.module.product.dao.ImportTaskMapper
import com.soofashion.mpts.module.product.entity.ImportTaskEntity
import com.soofashion.mpts.module.product.support.ImportProgressRegistry
import com.soofashion.mpts.module.product.support.TempFileMultipartFile
import com.soofashion.mpts.module.storage.service.FileStorageService
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import tools.jackson.databind.ObjectMapper
import java.util.concurrent.Executor

/**
 * 云仓库存导入任务化（复用 import_task，task_type=CLOUD_STOCK）。
 *
 * 提交只落库 + 入队，worker 异步执行，避免 4 万+行文件解析触发前端请求超时。
 */
@Service
class CloudStockImportTaskService(
    private val importTaskMapper: ImportTaskMapper,
    private val fileStorageService: FileStorageService,
    private val cloudStockImportService: CloudStockImportService,
    private val stockAvailabilityService: StockAvailabilityService,
    private val stockoutForecastCache: StockoutForecastCache,
    private val objectMapper: ObjectMapper,
    private val progressRegistry: ImportProgressRegistry,
    private val taskQueue: TaskQueue,
    @Qualifier("importTaskExecutor") private val fallbackExecutor: Executor
) {
    private val log = LoggerFactory.getLogger(CloudStockImportTaskService::class.java)

    fun submit(key: String, fileName: String, operator: String, mode: String? = null): Long {
        val normalizedMode = if (mode?.trim().equals("UPDATE", ignoreCase = true)) "UPDATE" else "CLEAR"
        val task = ImportTaskEntity(
            taskType = "CLOUD_STOCK",
            storageKey = key,
            fileName = fileName,
            payloadJson = objectMapper.writeValueAsString(mapOf("mode" to normalizedMode)),
            createdBy = operator
        )
        importTaskMapper.insert(task)
        val taskId = task.id!!
        progressRegistry.clearExpired()
        progressRegistry.start(taskId)
        val queued = taskQueue.publish(TaskJob(jobType = TaskJobTypes.IMPORT_CLOUD_STOCK, taskId = taskId))
        if (!queued) {
            log.warn("任务队列不可用，云仓库存导入任务 {} 降级到本地线程池执行", taskId)
            runCatching { fallbackExecutor.execute { executeTask(taskId) } }
        }
        return taskId
    }

    fun getTask(taskId: Long): ImportTaskEntity? = importTaskMapper.selectById(taskId)

    fun listRecent(operator: String, limit: Int = 20): List<ImportTaskView> =
        importTaskMapper.selectList(
            QueryWrapper<ImportTaskEntity>()
                .eq("task_type", "CLOUD_STOCK")
                .eq("created_by", operator)
                .orderByDesc("id")
                .last("LIMIT ${limit.coerceIn(1, 100)}")
        ).map { ImportTaskView.of(it, it.id?.let { id -> progressRegistry.get(id) }) }

    /** MQ worker 调用：执行导入 */
    fun executeTask(taskId: Long) {
        val task = importTaskMapper.selectById(taskId) ?: return
        val operator = task.createdBy.ifBlank { "system" }
        updateStatus(taskId, "PROCESSING")
        try {
            progressRegistry.update(taskId, 2, "正在读取文件…")
            // 大文件落临时文件，解析侧按需读流，避免整份进堆
            val fileName = task.fileName.ifBlank { TempFileMultipartFile.fileNameOf(task.storageKey) }
            val suffix = "." + task.storageKey.substringAfterLast('.', "tmp").take(8)
            // 导入模式存在 payload_json：UPDATE=更新导入，缺省/CLEAR=清空导入
            val updateMode = runCatching {
                task.payloadJson?.takeIf { it.isNotBlank() }?.let { json ->
                    objectMapper.readValue(json, Map::class.java)["mode"]?.toString()
                }?.equals("UPDATE", ignoreCase = true) == true
            }.getOrDefault(false)
            TempFileMultipartFile.of(fileStorageService.open(task.storageKey), fileName, suffix).use { file ->
                val result: CloudStockImportResult = cloudStockImportService.importExcel(
                    file, operator, replaceAll = !updateMode
                ) { percent, message ->
                    progressRegistry.update(taskId, percent, message)
                }
                if (result.success) {
                    stockAvailabilityService.invalidate()
                    stockoutForecastCache.invalidate()
                }
                val json = objectMapper.writeValueAsString(result)
                importTaskMapper.update(
                    null,
                    UpdateWrapper<ImportTaskEntity>().eq("id", taskId)
                        .set("status", "COMPLETED")
                        .set("result_json", json)
                )
                progressRegistry.update(
                    taskId,
                    100,
                    if (result.success) "导入完成" else "校验未通过，未写入"
                )
            }
        } catch (e: Exception) {
            log.error("云仓库存导入任务 {} 执行失败", taskId, e)
            importTaskMapper.update(
                null,
                UpdateWrapper<ImportTaskEntity>().eq("id", taskId)
                    .set("status", "FAILED")
                    .set("error_message", (e.message ?: "未知错误").take(500))
            )
            progressRegistry.update(taskId, 100, "导入失败")
        }
    }

    private fun updateStatus(taskId: Long, status: String) {
        importTaskMapper.update(
            null,
            UpdateWrapper<ImportTaskEntity>().eq("id", taskId).set("status", status)
        )
    }
}
