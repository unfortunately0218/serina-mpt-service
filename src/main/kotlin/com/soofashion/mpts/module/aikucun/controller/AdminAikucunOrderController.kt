package com.soofashion.mpts.module.aikucun.controller

import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.aikucun.dto.AikucunOrderDetailVO
import com.soofashion.mpts.module.aikucun.dto.AikucunOrderSyncStatusView
import com.soofashion.mpts.module.aikucun.dto.AikucunOrderSyncTriggerResult
import com.soofashion.mpts.module.aikucun.entity.AikucunOrderEntity
import com.soofashion.mpts.module.aikucun.service.AikucunOrderService
import com.soofashion.mpts.module.aikucun.service.AikucunOrderSyncService
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * 爱库存订单管理端接口 /api/admin/aikucun/orders（需要 order:aikucun 权限）。
 */
@RestController
@RequestMapping("/api/admin/aikucun/orders")
class AdminAikucunOrderController(
    private val orderService: AikucunOrderService,
    private val syncService: AikucunOrderSyncService
) {

    @RequiresPermission("order:aikucun:view")
    @GetMapping("/page")
    fun page(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) orderNo: String? = null,
        @RequestParam(required = false) status: Int? = null,
        @RequestParam(required = false) keyword: String? = null,
        @RequestParam(required = false) startTime: String? = null,
        @RequestParam(required = false) endTime: String? = null
    ): ResponseResult<Page<AikucunOrderEntity>> {
        return try {
            ResponseResult.success(
                orderService.page(
                    pageNum,
                    pageSize,
                    orderNo,
                    status,
                    keyword,
                    parseTime(startTime, true),
                    parseTime(endTime, false)
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询爱库存订单失败")
        }
    }

    @RequiresPermission("order:aikucun:view")
    @GetMapping("/sync-status")
    fun syncStatus(): ResponseResult<AikucunOrderSyncStatusView> {
        return ResponseResult.success(syncService.status())
    }

    @OperationLog(module = "爱库存订单", action = "手动同步订单")
    @RequiresPermission("order:aikucun:sync")
    @PostMapping("/sync")
    fun sync(): ResponseResult<AikucunOrderSyncTriggerResult> {
        return ResponseResult.success(syncService.trigger("manual"))
    }

    @RequiresPermission("order:aikucun:view")
    @GetMapping("/{orderNo}")
    fun detail(@PathVariable orderNo: String): ResponseResult<AikucunOrderDetailVO> {
        return try {
            val detail = orderService.detail(orderNo)
                ?: return ResponseResult.build(HttpStatus.NOT_FOUND, msg = "订单不存在")
            ResponseResult.success(detail)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询订单详情失败")
        }
    }

    private fun parseTime(text: String?, startOfDay: Boolean): LocalDateTime? {
        if (text.isNullOrBlank()) return null
        val trimmed = text.trim().replace(' ', 'T')
        return runCatching {
            LocalDateTime.parse(trimmed, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
        }.getOrElse {
            val date = LocalDate.parse(trimmed.substringBefore('T'))
            if (startOfDay) date.atStartOfDay() else date.atTime(23, 59, 59)
        }
    }

}
