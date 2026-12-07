package com.soofashion.mpts.module.compass.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.soofashion.mpts.common.mq.TaskJob
import com.soofashion.mpts.common.mq.TaskJobTypes
import com.soofashion.mpts.common.mq.TaskQueue
import com.soofashion.mpts.module.compass.dto.CompassImportResult
import com.soofashion.mpts.module.product.dao.ImportTaskMapper
import com.soofashion.mpts.module.product.entity.ImportTaskEntity
import com.soofashion.mpts.module.product.support.TempFileMultipartFile
import com.soofashion.mpts.module.storage.service.FileStorageService
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import tools.jackson.databind.ObjectMapper
import java.util.concurrent.Executor

/**
 * 罗盘销售导入任务化（复用 import_task，task_type=COMPASS，不建新表）。
 *
 * 提交只落库 + 入队，HTTP 线程立即返回；
 * worker 执行完导入后，把「汇总表重建、监控批次重算、货号列表图回填」
 * 作为独立后置任务再入队，互不阻塞。
 */
@Service
class CompassImportTaskService(
    private val importTaskMapper: ImportTaskMapper,
    private val fileStorageService: FileStorageService,
    private val compassSalesImportService: CompassSalesImportService,
    private val objectMapper: ObjectMapper,
    private val taskQueue: TaskQueue,
    @Qualifier("importTaskExecutor") private val fallbackExecutor: Executor
) {
    private val log = LoggerFactory.getLogger(CompassImportTaskService::class.java)

    fun submit(key: String, fileName: String, operator: String): Long {
        val task = ImportTaskEntity(
            taskType = "COMPASS",
            storageKey = key,
            fileName = fileName,
            createdBy = operator
        )
        importTaskMapper.insert(task)
        val taskId = task.id!!
        dispatch(taskId)
        return taskId
    }

    fun getTask(taskId: Long): ImportTaskEntity? = importTaskMapper.selectById(taskId)

    fun listRecent(operator: String, limit: Int = 20): List<ImportTaskEntity> =
        importTaskMapper.selectList(
            QueryWrapper<ImportTaskEntity>()
                .eq("task_type", "COMPASS")
                .eq("created_by", operator)
                .orderByDesc("id")
                .last("LIMIT $limit")
        )

    private fun dispatch(taskId: Long) {
        val queued = taskQueue.publish(TaskJob(jobType = TaskJobTypes.IMPORT_COMPASS_SALES, taskId = taskId))
        if (!queued) {
            log.warn("任务队列不可用，罗盘导入任务 {} 降级到本地线程池执行", taskId)
            runCatching { fallbackExecutor.execute { executeTask(taskId) } }
        }
    }

    /** MQ worker 调用：执行罗盘销售明细导入 */
    fun executeTask(taskId: Long) {
        val task = importTaskMapper.selectById(taskId) ?: return
        val operator = task.createdBy.ifBlank { "system" }
        updateStatus(taskId, "PROCESSING")
        try {
            // 大文件落临时文件后再交给解析器，避免整份文件读进堆
            val fileName = task.fileName.ifBlank { TempFileMultipartFile.fileNameOf(task.storageKey) }
            val suffix = "." + task.storageKey.substringAfterLast('.', "tmp").take(8)
            TempFileMultipartFile.of(fileStorageService.open(task.storageKey), fileName, suffix).use { file ->
                val result: CompassImportResult = compassSalesImportService.importExcel(file, operator)
                val json = objectMapper.writeValueAsString(result)
                importTaskMapper.update(
                    null,
                    UpdateWrapper<ImportTaskEntity>().eq("id", taskId)
                        .set("status", "COMPLETED")
                        .set("result_json", json)
                )
                if (result.success) {
                    enqueuePostTasks(result.batchNo)
                }
            }
        } catch (e: Exception) {
            log.error("罗盘销售导入任务 {} 执行失败", taskId, e)
            importTaskMapper.update(
                null,
                UpdateWrapper<ImportTaskEntity>().eq("id", taskId)
                    .set("status", "FAILED")
                    .set("error_message", (e.message ?: "未知错误").take(500))
            )
        }
    }

    /**
     * 导入成功后的后置任务：全部走 MQ 延后执行，不占用导入任务时间
     * 1. 罗盘汇总表重建（最重的一步，分钟级）
     * 2. 监控中的批次重算
     * 3. 货号列表图回填（唯品会图片还原为系统商品列表图）
     */
    private fun enqueuePostTasks(batchNo: String?) {
        taskQueue.publish(TaskJob(jobType = TaskJobTypes.POST_COMPASS_SUMMARY_REBUILD))
        taskQueue.publish(TaskJob(jobType = TaskJobTypes.POST_COMPASS_MONITOR_RECALC))
        if (!batchNo.isNullOrBlank()) {
            taskQueue.publish(
                TaskJob(
                    jobType = TaskJobTypes.POST_COMPASS_IMAGE_BACKFILL,
                    payload = """{"batchNo":"$batchNo"}"""
                )
            )
        }
    }

    private fun updateStatus(taskId: Long, status: String) {
        importTaskMapper.update(
            null,
            UpdateWrapper<ImportTaskEntity>().eq("id", taskId).set("status", status)
        )
    }
}
