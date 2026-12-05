package com.soofashion.mpts.module.storage.controller

import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.storage.dto.StorageMigrationPreview
import com.soofashion.mpts.module.storage.dto.StorageMigrationRequest
import com.soofashion.mpts.module.storage.dto.StorageMigrationStatus
import com.soofashion.mpts.module.storage.service.StorageMigrationService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * 文件存储迁移接口
 *
 * - preview：扫描待迁移文件（按源存储分组），不改动任何数据
 * - start  ：启动异步迁移，返回任务进度
 * - status ：轮询进度
 * - latest ：页面刷新后恢复最近一次任务
 */
@RestController
@RequestMapping("/api/storage/migration")
class StorageMigrationController(
    private val migrationService: StorageMigrationService
) {

    @RequiresPermission("system:config:view")
    @PostMapping("/preview")
    fun preview(@RequestBody request: StorageMigrationRequest): ResponseResult<StorageMigrationPreview> {
        return try {
            ResponseResult.success(migrationService.preview(request))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "扫描失败")
        }
    }

    @OperationLog(module = "文件存储", action = "迁移文件")
    @RequiresPermission("system:config:write")
    @PostMapping("/start")
    fun start(@RequestBody request: StorageMigrationRequest): ResponseResult<StorageMigrationStatus> {
        return try {
            ResponseResult.success(migrationService.start(request))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "启动迁移失败")
        }
    }

    @RequiresPermission("system:config:view")
    @GetMapping("/status")
    fun status(@RequestParam("id") id: String): ResponseResult<StorageMigrationStatus> {
        val status = migrationService.status(id)
            ?: return ResponseResult.error("迁移任务不存在或已过期")
        return ResponseResult.success(status)
    }

    @RequiresPermission("system:config:view")
    @GetMapping("/latest")
    fun latest(): ResponseResult<StorageMigrationStatus?> =
        ResponseResult.success(migrationService.latest())
}
