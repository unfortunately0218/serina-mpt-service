package com.soofashion.mpts.module.inventory.controller

import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.inventory.dto.ImportTaskView
import com.soofashion.mpts.module.inventory.entity.WarehouseBoxStockEntity
import com.soofashion.mpts.module.inventory.service.BoxStockImportTaskService
import com.soofashion.mpts.module.inventory.service.BoxStockQueryService
import com.soofashion.mpts.module.product.support.ImportProgressRegistry
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * 箱及仓位库存管理端接口（需要 inventory:box-stock 权限）
 */
@RestController
@RequestMapping("/api/warehouse/box-stock")
class BoxStockController(
    private val importTaskService: BoxStockImportTaskService,
    private val queryService: BoxStockQueryService,
    private val progressRegistry: ImportProgressRegistry
) {

    /**
     * 提交导入任务：分片上传拿到存储 key 后调用，异步解析。
     * mode：CLEAR 清空导入（默认，整表覆盖）/ UPDATE 更新导入（按唯一键 upsert）。
     */
    @OperationLog(module = "库存管理", action = "提交箱及仓位库存导入任务")
    @RequiresPermission("inventory:box-stock:import")
    @PostMapping("/import/task")
    fun importTask(
        @RequestParam("key") key: String,
        @RequestParam(value = "fileName", required = false, defaultValue = "") fileName: String,
        @RequestParam(value = "mode", required = false, defaultValue = "CLEAR") mode: String
    ): ResponseResult<Long> {
        return try {
            ResponseResult.success(importTaskService.submit(key, fileName, currentUsername(), mode))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "提交库存导入任务失败")
        }
    }

    @RequiresPermission("inventory:box-stock:view")
    @GetMapping("/task/{id}")
    fun getTask(@PathVariable("id") id: Long): ResponseResult<ImportTaskView> {
        val task = importTaskService.getTask(id)
            ?: return ResponseResult.error("任务不存在：$id")
        return ResponseResult.success(ImportTaskView.of(task, progressRegistry.get(id)))
    }

    /**
     * 最近导入任务（当前用户，含实时进度）。
     */
    @RequiresPermission("inventory:box-stock:view")
    @GetMapping("/tasks")
    fun listTasks(
        @RequestParam(defaultValue = "20") limit: Int
    ): ResponseResult<List<ImportTaskView>> {
        return ResponseResult.success(importTaskService.listRecent(currentUsername(), limit))
    }

    /**
     * 仓库下拉选项（当前库存表中实际存在的仓库名）。
     */
    @RequiresPermission("inventory:box-stock:view")
    @GetMapping("/warehouses")
    fun warehouses(): ResponseResult<List<String>> {
        return try {
            ResponseResult.success(queryService.warehouses())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询仓库列表失败")
        }
    }

    /**
     * 分页查询库存快照。
     */
    @RequiresPermission("inventory:box-stock:view")
    @GetMapping("/page")
    fun page(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) keyword: String? = null,
        @RequestParam(required = false) stockType: String? = null,
        @RequestParam(required = false) location: String? = null,
        @RequestParam(required = false) warehouseName: String? = null
    ): ResponseResult<Page<WarehouseBoxStockEntity>> {
        return try {
            ResponseResult.success(
                queryService.page(pageNum, pageSize, keyword, stockType, location, warehouseName)
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询箱及仓位库存失败")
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
