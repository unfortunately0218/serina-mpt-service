package com.soofashion.mpts.module.aikucun.controller

import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.aikucun.dto.AikucunProductSyncResult
import com.soofashion.mpts.module.aikucun.dto.AikucunProductSyncStatusView
import com.soofashion.mpts.module.aikucun.service.AikucunProductSyncService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * 爱库存平台商品同步 /api/admin/aikucun/products（需要 order:aikucun 权限）。
 */
@RestController
@RequestMapping("/api/admin/aikucun/products")
class AdminAikucunProductController(
    private val syncService: AikucunProductSyncService
) {

    @RequiresPermission("order:aikucun:view")
    @GetMapping("/sync-status")
    fun syncStatus(): ResponseResult<AikucunProductSyncStatusView> {
        return ResponseResult.success(syncService.status())
    }

    @OperationLog(module = "爱库存商品", action = "手动同步商品")
    @RequiresPermission("order:aikucun:sync")
    @PostMapping("/sync")
    fun sync(): ResponseResult<AikucunProductSyncResult> {
        return try {
            ResponseResult.success(syncService.syncNow("manual"))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "同步爱库存商品失败")
        }
    }

}
