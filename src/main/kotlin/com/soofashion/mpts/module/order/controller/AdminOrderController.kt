package com.soofashion.mpts.module.order.controller

import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.order.dto.CloseOrderDTO
import com.soofashion.mpts.module.order.dto.OrderConfigDTO
import com.soofashion.mpts.module.order.dto.RemarkOrderDTO
import com.soofashion.mpts.module.order.dto.ShipOrderDTO
import com.soofashion.mpts.module.order.entity.BizOrderEntity
import com.soofashion.mpts.module.order.service.OrderCoreService
import com.soofashion.mpts.module.order.vo.OrderDetailVO
import org.springframework.web.bind.annotation.*
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * 管理端订单接口 /api/admin/order（需要 order:list 权限）
 */
@RestController
@RequestMapping("/api/admin/order")
class AdminOrderController(
    private val orderCoreService: OrderCoreService,
    private val authHelper: OrderAuthHelper
) {
    private val dateTimeFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd[ HH:mm:ss]")

    /**
     * 订单分页（orderNo/status/buyerUsername/payChannel/时间范围）
     */
    @RequiresPermission("order:list:view")
    @GetMapping("/page")
    fun page(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) orderNo: String? = null,
        @RequestParam(required = false) status: Int? = null,
        @RequestParam(required = false) buyerUsername: String? = null,
        @RequestParam(required = false) payChannel: String? = null,
        @RequestParam(required = false) startTime: String? = null,
        @RequestParam(required = false) endTime: String? = null
    ): ResponseResult<Page<BizOrderEntity>> {
        return try {
            ResponseResult.success(
                orderCoreService.adminPage(
                    pageNum, pageSize, orderNo, status, buyerUsername, payChannel,
                    parseTime(startTime, true), parseTime(endTime, false)
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询订单失败")
        }
    }

    /**
     * 订单详情（含 items、logs）
     */
    @RequiresPermission("order:list:view")
    @GetMapping("/{orderNo}")
    fun detail(@PathVariable orderNo: String): ResponseResult<OrderDetailVO> {
        return try {
            ResponseResult.success(orderCoreService.detail(orderNo))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询订单失败")
        }
    }

    /**
     * 发货（20 -> 30，扣减 stock/locked_stock）
     */
    @OperationLog(module = "订单管理", action = "订单发货")
    @RequiresPermission("order:list:ship")
    @PutMapping("/{orderNo}/ship")
    fun ship(
        @PathVariable orderNo: String,
        @RequestBody dto: ShipOrderDTO
    ): ResponseResult<Boolean> {
        return try {
            val operator = authHelper.currentUser().username
            orderCoreService.ship(orderNo, dto.shipCompany, dto.shipTrackingNo, operator)
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "发货失败")
        }
    }

    /**
     * 关闭（已支付后关闭 -> 60，退款仅记录）
     */
    @OperationLog(module = "订单管理", action = "关闭订单")
    @RequiresPermission("order:list:close")
    @PutMapping("/{orderNo}/close")
    fun close(
        @PathVariable orderNo: String,
        @RequestBody(required = false) dto: CloseOrderDTO?
    ): ResponseResult<Boolean> {
        return try {
            val operator = authHelper.currentUser().username
            orderCoreService.close(orderNo, dto?.closeReason, operator)
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "关闭订单失败")
        }
    }

    /**
     * 修改备注
     */
    @OperationLog(module = "订单管理", action = "修改订单备注")
    @RequiresPermission("order:list:remark")
    @PutMapping("/{orderNo}/remark")
    fun remark(
        @PathVariable orderNo: String,
        @RequestBody(required = false) dto: RemarkOrderDTO?
    ): ResponseResult<Boolean> {
        return try {
            orderCoreService.updateRemark(orderNo, dto?.remark)
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "修改备注失败")
        }
    }

    /**
     * 查询超时配置（order.pay.timeout.minutes）
     */
    @RequiresPermission("system:config:view")
    @GetMapping("/config")
    fun getConfig(): ResponseResult<Long> {
        return try {
            ResponseResult.success(orderCoreService.getTimeoutMinutes())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询配置失败")
        }
    }

    /**
     * 修改超时配置（保存后 refreshCache）
     */
    @OperationLog(module = "订单管理", action = "修改订单超时配置")
    @RequiresPermission("system:config:write")
    @PutMapping("/config")
    fun setConfig(@RequestBody dto: OrderConfigDTO): ResponseResult<Boolean> {
        return try {
            orderCoreService.updateTimeoutMinutes(dto.value)
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "修改配置失败")
        }
    }

    /**
     * 解析时间参数：起止兼容 "yyyy-MM-dd" 与 "yyyy-MM-dd HH:mm:ss"。
     */
    private fun parseTime(text: String?, startOfDay: Boolean): LocalDateTime? {
        if (text.isNullOrBlank()) return null
        val trimmed = text.trim().replace(' ', 'T')
        return runCatching {
            LocalDateTime.parse(trimmed)
        }.getOrElse {
            val date = java.time.LocalDate.parse(trimmed.substringBefore('T'))
            if (startOfDay) date.atStartOfDay() else date.atTime(23, 59, 59)
        }
    }
}
