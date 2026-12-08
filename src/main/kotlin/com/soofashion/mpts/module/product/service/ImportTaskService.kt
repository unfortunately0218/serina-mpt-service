package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.fasterxml.jackson.databind.ObjectMapper
import com.soofashion.mpts.common.mq.TaskJob
import com.soofashion.mpts.common.mq.TaskJobTypes
import com.soofashion.mpts.common.mq.TaskQueue
import com.soofashion.mpts.module.compass.service.CompassSummaryService
import com.soofashion.mpts.module.inventory.service.StockoutForecastCache
import com.soofashion.mpts.module.product.dao.ImportTaskMapper
import com.soofashion.mpts.module.product.dto.ImportResult
import com.soofashion.mpts.module.product.dto.ProductImportOptions
import com.soofashion.mpts.module.product.entity.ImportTaskEntity
import com.soofashion.mpts.module.product.support.InMemoryMultipartFile
import com.soofashion.mpts.module.storage.service.FileStorageService
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import java.util.concurrent.Executor

/**
 * 商品资料 / 图片包导入任务
 *
 * 提交只落库并入队，真正的解析在 MQ worker 线程执行，HTTP 请求立即返回任务ID；
 * 队列不可用时降级为本地线程池执行，保证导入能力不丢失。
 */
@Service
class ImportTaskService(
    private val importTaskMapper: ImportTaskMapper,
    private val fileStorageService: FileStorageService,
    private val productImportService: ProductImportService,
    private val productSizeImportService: ProductSizeImportService,
    private val productSupplierImportService: ProductSupplierImportService,
    private val productImageImportService: ProductImageImportService,
    private val compassSummaryService: CompassSummaryService,
    private val stockoutForecastCache: StockoutForecastCache,
    private val objectMapper: ObjectMapper,
    private val taskQueue: TaskQueue,
    @Qualifier("importTaskExecutor") private val fallbackExecutor: Executor
) {
    private val log = LoggerFactory.getLogger(ImportTaskService::class.java)

    fun submitExcel(
        key: String,
        fileName: String,
        operator: String,
        options: ProductImportOptions = ProductImportOptions()
    ): Long {
        val task = ImportTaskEntity(
            taskType = "EXCEL",
            storageKey = key,
            fileName = fileName,
            createdBy = operator,
            payloadJson = objectMapper.writeValueAsString(options)
        )
        importTaskMapper.insert(task)
        val taskId = task.id!!
        dispatch(TaskJobTypes.IMPORT_PRODUCT_EXCEL, taskId)
        return taskId
    }

    fun submitImages(key: String, fileName: String, operator: String): Long {
        val task = ImportTaskEntity(
            taskType = "IMAGES",
            storageKey = key,
            fileName = fileName,
            createdBy = operator
        )
        importTaskMapper.insert(task)
        val taskId = task.id!!
        dispatch(TaskJobTypes.IMPORT_PRODUCT_IMAGES, taskId)
        return taskId
    }

    fun submitSize(key: String, fileName: String, operator: String): Long {
        val task = ImportTaskEntity(
            taskType = "SIZE",
            storageKey = key,
            fileName = fileName,
            createdBy = operator
        )
        importTaskMapper.insert(task)
        val taskId = task.id!!
        dispatch(TaskJobTypes.IMPORT_PRODUCT_SIZE, taskId)
        return taskId
    }

    fun submitSupplier(key: String, fileName: String, operator: String): Long {
        val task = ImportTaskEntity(
            taskType = "SUPPLIER",
            storageKey = key,
            fileName = fileName,
            createdBy = operator
        )
        importTaskMapper.insert(task)
        val taskId = task.id!!
        dispatch(TaskJobTypes.IMPORT_PRODUCT_SUPPLIER, taskId)
        return taskId
    }

    fun getTask(taskId: Long): ImportTaskEntity? =
        importTaskMapper.selectById(taskId)

    fun listRecentTasks(operator: String, limit: Int = 20): List<ImportTaskEntity> {
        val wrapper = QueryWrapper<ImportTaskEntity>()
            .`in`("task_type", "EXCEL", "SIZE", "SUPPLIER", "IMAGES")
            .eq("created_by", operator)
            .orderByDesc("id")
            .last("LIMIT ${limit.coerceIn(1, 100)}")
        return importTaskMapper.selectList(wrapper)
    }

    /** 入队；Redis 不可用时回退到本地线程池，避免任务卡在 PENDING */
    private fun dispatch(jobType: String, taskId: Long) {
        val queued = taskQueue.publish(TaskJob(jobType = jobType, taskId = taskId))
        if (!queued) {
            log.warn("任务队列不可用，导入任务 {} 降级到本地线程池执行", taskId)
            runCatching { fallbackExecutor.execute { executeTask(taskId) } }
        }
    }

    /** MQ worker 调用：执行导入任务 */
    fun executeTask(taskId: Long) {
        val task = importTaskMapper.selectById(taskId) ?: return
        updateStatus(taskId, "PROCESSING")
        try {
            val bytes = fileStorageService.open(task.storageKey).use { it.readAllBytes() }
            val file = InMemoryMultipartFile(bytes, task.fileName.ifBlank { InMemoryMultipartFile.fileNameOf(task.storageKey) })

            val result: ImportResult = when (task.taskType) {
                "EXCEL" -> productImportService.importExcel(
                    file,
                    parseImportOptions(task.payloadJson)
                )
                "SIZE" -> productSizeImportService.importExcel(file)
                "SUPPLIER" -> productSupplierImportService.importExcel(file)
                "IMAGES" -> productImageImportService.importZip(file)
                else -> ImportResult.failure("未知任务类型：${task.taskType}")
            }

            if (result.success && (task.taskType == "SUPPLIER" || task.taskType == "EXCEL")) {
                // 商品/供应商变化后刷新货号供应商映射，并让库存看板维度缓存立即失效
                runCatching { compassSummaryService.refreshSupplierMapping() }
                    .onFailure { log.warn("导入后刷新货号供应商映射失败：{}", it.message) }
                stockoutForecastCache.invalidate()
            }

            val json = objectMapper.writeValueAsString(result)
            importTaskMapper.update(null,
                UpdateWrapper<ImportTaskEntity>().eq("id", taskId)
                    .set("status", "COMPLETED")
                    .set("result_json", json)
            )
        } catch (e: Exception) {
            log.error("导入任务 {} 执行失败", taskId, e)
            importTaskMapper.update(null,
                UpdateWrapper<ImportTaskEntity>().eq("id", taskId)
                    .set("status", "FAILED")
                    .set("error_message", (e.message ?: "未知错误").take(500))
            )
        }
    }

    private fun updateStatus(taskId: Long, status: String) {
        importTaskMapper.update(null,
            UpdateWrapper<ImportTaskEntity>().eq("id", taskId).set("status", status)
        )
    }

    /** 旧任务没有 payload，按全字段可写处理 */
    private fun parseImportOptions(payloadJson: String?): ProductImportOptions {
        if (payloadJson.isNullOrBlank()) return ProductImportOptions()
        return runCatching {
            objectMapper.readValue(payloadJson, ProductImportOptions::class.java)
        }.getOrDefault(ProductImportOptions())
    }
}
