package com.soofashion.mpts.module.compass.controller

import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.compass.dto.CompassImportResult
import com.soofashion.mpts.module.compass.entity.CompassSkuSalesEntity
import com.soofashion.mpts.module.compass.service.CompassImportTaskService
import com.soofashion.mpts.module.compass.service.CompassMonitorService
import com.soofashion.mpts.module.compass.service.CompassSalesImportService
import com.soofashion.mpts.module.compass.service.CompassSalesQueryService
import com.soofashion.mpts.module.inventory.service.StockAvailabilityService
import com.soofashion.mpts.module.product.support.TempFileMultipartFile
import com.soofashion.mpts.module.storage.service.FileStorageService
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 罗盘「货号粒度销售明细」管理端接口（按 compass:sales 权限码鉴权）
 */
@RestController
@RequestMapping("/api/compass/sales")
class CompassSalesController(
    private val importService: CompassSalesImportService,
    private val queryService: CompassSalesQueryService,
    private val importTaskService: CompassImportTaskService,
    private val monitorService: CompassMonitorService,
    private val stockAvailabilityService: StockAvailabilityService,
    private val fileStorageService: FileStorageService
) {

    private val dateFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    /**
     * 分片上传完成后，按存储 key 导入 Excel。
     * 复用分片上传 key -> FileStorageService.open -> POI 两遍法 -> upsert。
     */
    @OperationLog(module = "罗盘销售", action = "罗盘销售明细导入")
    @RequiresPermission("compass:sales:import")
    @PostMapping("/import/key")
    fun importByKey(@RequestParam("key") key: String): ResponseResult<CompassImportResult> {
        return try {
            // 落临时文件后解析，避免整份文件读进堆
            val fileName = TempFileMultipartFile.fileNameOf(key)
            val suffix = "." + key.substringAfterLast('.', "tmp").take(8)
            TempFileMultipartFile.of(fileStorageService.open(key), fileName, suffix).use { file ->
                val result = importService.importExcel(file, currentUsername())
                if (result.success) {
                    stockAvailabilityService.invalidate()
                    try {
                        monitorService.recalculateActiveBatches()
                    } catch (_: Exception) {
                        // 监控重算失败不影响导入结果
                    }
                }
                ResponseResult.success(result)
            }
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "罗盘销售明细导入失败")
        }
    }

    /**
     * 任务制导入：提交后立即返回 taskId，异步执行。
     */
    @OperationLog(module = "罗盘销售", action = "提交罗盘销售导入任务")
    @RequiresPermission("compass:sales:import")
    @PostMapping("/import/task")
    fun importTask(
        @RequestParam("key") key: String,
        @RequestParam(value = "fileName", required = false, defaultValue = "") fileName: String
    ): ResponseResult<Long> {
        return try {
            ResponseResult.success(importTaskService.submit(key, fileName, currentUsername()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "提交罗盘销售导入任务失败")
        }
    }

    @RequiresPermission("compass:sales:view")
    @GetMapping("/task/{id}")
    fun getTask(@PathVariable("id") id: Long): ResponseResult<Any> {
        val task = importTaskService.getTask(id)
            ?: return ResponseResult.error("任务不存在：$id")
        return ResponseResult.success(task)
    }

    @RequiresPermission("compass:sales:view")
    @GetMapping("/tasks")
    fun listTasks(@RequestParam(defaultValue = "20") limit: Int): ResponseResult<Any> {
        return ResponseResult.success(importTaskService.listRecent(currentUsername(), limit))
    }

    /**
     * 分页查询：stat_date desc, id desc；日期区间 + msn/osn 模糊。
     */
    @RequiresPermission("compass:sales:view")
    @GetMapping("/page")
    fun page(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) startDate: String? = null,
        @RequestParam(required = false) endDate: String? = null,
        @RequestParam(required = false) msn: String? = null,
        @RequestParam(required = false) osn: String? = null
    ): ResponseResult<Page<CompassSkuSalesEntity>> {
        return try {
            val start = parseDate(startDate, true)
            val end = parseDate(endDate, false)
            ResponseResult.success(queryService.page(pageNum, pageSize, start, end, msn, osn))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询罗盘销售明细失败")
        }
    }

    private fun parseDate(text: String?, startOfDay: Boolean): LocalDate? {
        if (text.isNullOrBlank()) return null
        val trimmed = text.trim().take(10)
        return runCatching { LocalDate.parse(trimmed, dateFmt) }.getOrElse {
            throw IllegalArgumentException("日期格式非法（需 yyyy-MM-dd）：$text")
        }
    }

    private fun currentUsername(): String {
        val auth = SecurityContextHolder.getContext().authentication ?: return "system"
        val principal = auth.principal
        return if (principal is org.springframework.security.core.userdetails.UserDetails) {
            principal.username
        } else "system"
    }
}
