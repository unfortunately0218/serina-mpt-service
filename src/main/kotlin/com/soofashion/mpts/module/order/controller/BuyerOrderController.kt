package com.soofashion.mpts.module.order.controller

import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.order.dto.CancelOrderDTO
import com.soofashion.mpts.module.order.dto.PlaceOrderDTO
import com.soofashion.mpts.module.order.entity.BizOrderEntity
import com.soofashion.mpts.module.order.service.OrderCoreService
import com.soofashion.mpts.module.order.vo.OrderDetailVO
import org.springframework.web.bind.annotation.*

/**
 * 买家端订单接口 /api/buyer/order
 */
@RestController
@RequestMapping("/api/buyer/order")
class BuyerOrderController(
    private val orderCoreService: OrderCoreService,
    private val authHelper: OrderAuthHelper
) {

    /**
     * 下单
     */
    @PostMapping("/place")
    fun place(@RequestBody dto: PlaceOrderDTO): ResponseResult<BizOrderEntity> {
        return try {
            val user = authHelper.currentUser()
            val order = orderCoreService.place(user.getUserId(), user.username, dto)
            ResponseResult.success(order)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "下单失败")
        }
    }

    /**
     * 我的订单分页
     */
    @GetMapping("/page")
    fun page(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) status: Int? = null
    ): ResponseResult<Page<BizOrderEntity>> {
        return try {
            val user = authHelper.currentUser()
            ResponseResult.success(orderCoreService.pageMine(user.getUserId(), pageNum, pageSize, status))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询订单失败")
        }
    }

    /**
     * 订单详情（仅本人）
     */
    @GetMapping("/{orderNo}")
    fun detail(@PathVariable orderNo: String): ResponseResult<OrderDetailVO> {
        return try {
            val user = authHelper.currentUser()
            val vo = orderCoreService.detail(orderNo)
            if (vo.order.buyerUserId != user.getUserId()) {
                return ResponseResult.error("无权查看该订单")
            }
            ResponseResult.success(vo)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询订单失败")
        }
    }

    /**
     * 取消订单（仅待支付，释放库存）
     */
    @PutMapping("/{orderNo}/cancel")
    fun cancel(
        @PathVariable orderNo: String,
        @RequestBody(required = false) dto: CancelOrderDTO?
    ): ResponseResult<Boolean> {
        return try {
            val user = authHelper.currentUser()
            orderCoreService.cancel(orderNo, user.getUserId(), dto?.reason, user.username)
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "取消订单失败")
        }
    }

    /**
     * 确认收货（仅待收货）
     */
    @PutMapping("/{orderNo}/confirm")
    fun confirm(@PathVariable orderNo: String): ResponseResult<Boolean> {
        return try {
            val user = authHelper.currentUser()
            orderCoreService.confirmReceive(orderNo, user.getUserId())
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "确认收货失败")
        }
    }
}
