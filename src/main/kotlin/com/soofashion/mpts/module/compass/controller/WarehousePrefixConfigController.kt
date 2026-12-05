package com.soofashion.mpts.module.compass.controller

import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.compass.dto.WarehousePrefixGroupRequest
import com.soofashion.mpts.module.compass.entity.WarehousePrefixConfigEntity
import com.soofashion.mpts.module.compass.service.WarehousePrefixConfigService
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/compass/warehouse-prefix")
class WarehousePrefixConfigController(
    private val service: WarehousePrefixConfigService
) {

    @RequiresPermission("compass:warehouse-prefix:view")
    @GetMapping("/list")
    fun list(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) keyword: String?
    ): ResponseResult<*> {
        return ResponseResult.success(service.page(pageNum, pageSize, keyword))
    }

    @RequiresPermission("compass:warehouse-prefix:view")
    @GetMapping("/all")
    fun all(): ResponseResult<*> {
        return ResponseResult.success(service.listAll())
    }

    @RequiresPermission("compass:warehouse-prefix:view")
    @GetMapping("/available-prefixes")
    fun availablePrefixes(
        @RequestParam(defaultValue = "1") prefixLength: Int
    ): ResponseResult<*> {
        return ResponseResult.success(service.listAvailablePrefixes(prefixLength))
    }

    /** 仓库维度配置：一个仓库可绑定多个前缀 */
    @RequiresPermission("compass:warehouse-prefix:view")
    @GetMapping("/groups")
    fun groups(@RequestParam(required = false) keyword: String?): ResponseResult<*> {
        return ResponseResult.success(service.groups(keyword))
    }

    @OperationLog(module = "款号前缀分仓", action = "保存分仓配置")
    @RequiresPermission("compass:warehouse-prefix:create")
    @PostMapping("/groups")
    fun saveGroup(@RequestBody request: WarehousePrefixGroupRequest): ResponseResult<*> {
        service.saveGroup(request)
        return ResponseResult.success(null)
    }

    @OperationLog(module = "款号前缀分仓", action = "删除分仓配置")
    @RequiresPermission("compass:warehouse-prefix:delete")
    @DeleteMapping("/groups")
    fun deleteGroup(@RequestParam warehouseName: String): ResponseResult<*> {
        service.deleteGroup(warehouseName)
        return ResponseResult.success(null)
    }

    @OperationLog(module = "款号前缀分仓", action = "新增前缀规则")
    @RequiresPermission("compass:warehouse-prefix:create")
    @PostMapping
    fun add(@RequestBody entity: WarehousePrefixConfigEntity): ResponseResult<*> {
        val id = service.add(entity)
        return ResponseResult.success(mapOf("id" to id))
    }

    @OperationLog(module = "款号前缀分仓", action = "更新前缀规则")
    @RequiresPermission("compass:warehouse-prefix:edit")
    @PutMapping
    fun update(@RequestBody entity: WarehousePrefixConfigEntity): ResponseResult<*> {
        service.update(entity)
        return ResponseResult.success(null)
    }

    @OperationLog(module = "款号前缀分仓", action = "删除前缀规则")
    @RequiresPermission("compass:warehouse-prefix:delete")
    @DeleteMapping("/{id}")
    fun delete(@PathVariable id: Long): ResponseResult<*> {
        service.delete(id)
        return ResponseResult.success(null)
    }
}
