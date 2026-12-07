package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.soofashion.mpts.module.product.dao.ProductExportTaskMapper
import com.soofashion.mpts.module.product.dto.ProductExportTaskDTO
import com.soofashion.mpts.module.product.entity.ProductExportTaskEntity
import com.soofashion.mpts.module.storage.service.ContentHash
import com.soofashion.mpts.module.storage.service.FileStorageService
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import tools.jackson.databind.ObjectMapper
import java.io.InputStream
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor

/**
 * 商品导出任务：Excel 资料 / 图片压缩包异步生成，完成后文件落存储，可随时下载。
 */
@Service
class ProductExportTaskService(
    private val exportTaskMapper: ProductExportTaskMapper,
    private val productService: ProductService,
    private val productExportService: ProductExportService,
    private val fileStorageService: FileStorageService,
    private val objectMapper: ObjectMapper,
    @Qualifier("importTaskExecutor") private val taskExecutor: Executor
) {

    private val log = LoggerFactory.getLogger(ProductExportTaskService::class.java)

    private data class ExportProgress(val percent: Int, val message: String)
    private val progressMap = ConcurrentHashMap<Long, ExportProgress>()

    fun submit(request: ProductExportTaskDTO, operator: String): Long {
        val type = normalizeType(request.exportType)
        val task = ProductExportTaskEntity(
            taskType = type,
            status = "PENDING",
            fileName = defaultFileName(type),
            paramsJson = objectMapper.writeValueAsString(request),
            createdBy = operator,
            createTime = LocalDateTime.now()
        )
        exportTaskMapper.insert(task)
        val taskId = task.id!!
        taskExecutor.execute { runTask(taskId) }
        return taskId
    }

    fun getTask(taskId: Long): ProductExportTaskEntity? =
        exportTaskMapper.selectById(taskId)

    fun listRecentTasks(operator: String, limit: Int = 20): List<ProductExportTaskEntity> =
        exportTaskMapper.selectList(
            QueryWrapper<ProductExportTaskEntity>()
                .eq("created_by", operator)
                .orderByDesc("id")
                .last("LIMIT ${limit.coerceIn(1, 100)}")
        ).map { task ->
            val progress = task.id?.let { progressMap[it] }
            task.copy(progress = progress?.percent, progressMessage = progress?.message)
        }

    fun openFile(task: ProductExportTaskEntity): InputStream? {
        val key = task.storageKey?.takeIf { it.isNotBlank() } ?: return null
        return fileStorageService.open(key)
    }

    private fun runTask(taskId: Long) {
        val task = exportTaskMapper.selectById(taskId) ?: return
        updateStatus(taskId, "PROCESSING")
        report(taskId, 2, "正在解析导出条件…")
        try {
            val request = objectMapper.readValue(task.paramsJson ?: "{}", ProductExportTaskDTO::class.java)
            val products = productService.listForExport(
                ids = request.ids?.filter { it > 0 }?.distinct()?.takeIf { it.isNotEmpty() },
                name = request.name,
                osn = request.osn,
                msn = request.msn,
                category = request.category,
                brandSn = request.brandSn,
                supplier = request.supplier,
                supplierCode = request.supplierCode,
                status = request.status,
                salesTier = request.salesTier,
                exclusivePlatform = request.exclusivePlatform,
                reservedPlatform = request.reservedPlatform,
                seasons = request.seasons
            )
            if (products.isEmpty()) throw IllegalArgumentException("当前条件下没有可导出的商品")
            report(taskId, 10, "共 ${products.size} 个商品，正在生成文件…")

            if (task.taskType == "OFFERING") {
                val rows = productService.listForOffering(
                    ids = request.ids?.filter { it > 0 }?.distinct()?.takeIf { it.isNotEmpty() },
                    name = request.name,
                    osn = request.osn,
                    msn = request.msn,
                    category = request.category,
                    brandSn = request.brandSn,
                    supplier = request.supplier,
                    supplierCode = request.supplierCode,
                    status = request.status,
                    salesTier = request.salesTier,
                    exclusivePlatform = request.exclusivePlatform,
                    reservedPlatform = request.reservedPlatform,
                    seasons = request.seasons,
                    offlineStyle = request.offlineStyle
                )
                if (rows.isEmpty()) throw IllegalArgumentException("当前条件下没有可导出的商品")
                report(taskId, 10, "共 ${rows.size} 个商品，正在生成货盘表…")
                val bytes = productExportService.exportOfferingSheet(
                    rows,
                    OfferingFields.normalize(request.fields)
                ) { percent, message ->
                    report(taskId, percent, message)
                }
                report(taskId, 92, "正在保存文件…")
                val key = fileStorageService.contentKeyOf(bytes, "product-offering.xlsx")
                val stored = fileStorageService.store(key, bytes, EXCEL_CONTENT_TYPE)
                complete(taskId, stored.key, stored.size, rows.size, 0)
            } else if (task.taskType == "EXCEL") {
                val bytes = productExportService.exportExcel(products) { percent, message ->
                    report(taskId, percent, message)
                }
                report(taskId, 92, "正在保存文件…")
                val key = fileStorageService.contentKeyOf(bytes, "product-export.xlsx")
                val stored = fileStorageService.store(key, bytes, EXCEL_CONTENT_TYPE)
                complete(taskId, stored.key, stored.size, products.size, 0)
            } else {
                var imageCount = 0
                val temp = Files.createTempFile("product-export-", ".zip")
                try {
                    Files.newOutputStream(temp).use { out ->
                        imageCount = productExportService.writeImageZip(products, out) { percent, message ->
                            report(taskId, percent, message)
                        }
                    }
                    if (imageCount == 0) throw IllegalArgumentException("当前商品没有可导出的图片")
                    report(taskId, 92, "正在保存文件…")
                    val size = Files.size(temp)
                    val key = fileStorageService.contentKey(
                        ContentHash.md5OfFile(temp),
                        "product-export.zip"
                    )
                    val stored = Files.newInputStream(temp).use {
                        fileStorageService.store(key, it, size, ZIP_CONTENT_TYPE)
                    }
                    complete(taskId, stored.key, stored.size, products.size, imageCount)
                } finally {
                    runCatching { Files.deleteIfExists(temp) }
                }
            }
        } catch (e: Exception) {
            log.error("商品导出任务 {} 执行失败", taskId, e)
            exportTaskMapper.update(
                null,
                UpdateWrapper<ProductExportTaskEntity>().eq("id", taskId)
                    .set("status", "FAILED")
                    .set("error_message", (e.message ?: "未知错误").take(500))
            )
            progressMap.remove(taskId)
        }
    }

    private fun report(taskId: Long, percent: Int, message: String) {
        progressMap[taskId] = ExportProgress(percent.coerceIn(0, 100), message)
    }

    private fun complete(taskId: Long, storageKey: String, fileSize: Long, itemCount: Int, imageCount: Int) {
        exportTaskMapper.update(
            null,
            UpdateWrapper<ProductExportTaskEntity>().eq("id", taskId)
                .set("status", "COMPLETED")
                .set("storage_key", storageKey)
                .set("file_size", fileSize)
                .set("item_count", itemCount)
                .set("image_count", imageCount)
                .set("error_message", null)
        )
        progressMap.remove(taskId)
    }

    private fun updateStatus(taskId: Long, status: String) {
        exportTaskMapper.update(
            null,
            UpdateWrapper<ProductExportTaskEntity>().eq("id", taskId).set("status", status)
        )
    }

    private fun normalizeType(raw: String?): String {
        val type = raw?.trim()?.uppercase().orEmpty()
        require(type == "EXCEL" || type == "IMAGES" || type == "OFFERING") {
            "不支持的导出类型：${raw ?: ""}"
        }
        return type
    }

    private fun defaultFileName(type: String): String {
        val stamp = LocalDateTime.now().format(STAMP)
        return when (type) {
            "EXCEL" -> "商品资料_$stamp.xlsx"
            "OFFERING" -> "货盘表_$stamp.xlsx"
            else -> "商品图片_$stamp.zip"
        }
    }

    companion object {
        private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
        const val EXCEL_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        const val ZIP_CONTENT_TYPE = "application/zip"
    }
}
