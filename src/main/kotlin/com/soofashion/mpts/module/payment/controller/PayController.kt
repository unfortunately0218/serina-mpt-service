package com.soofashion.mpts.module.payment.controller

import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.payment.channel.PayConfigException
import com.soofashion.mpts.module.payment.service.PaymentService
import com.soofashion.mpts.module.user.security.CustomUserDetails
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * 买家侧支付接口（需登录）。
 */
@RestController
@RequestMapping("/api/pay")
class PayController(
    private val paymentService: PaymentService
) {

    data class CreatePayRequest(val orderNo: String = "", val channel: String = "")

    @PostMapping("/create")
    fun create(@RequestBody body: CreatePayRequest): ResponseResult<Any> {
        if (body.orderNo.isBlank() || body.channel.isBlank()) {
            return ResponseResult.error("orderNo 与 channel 不能为空")
        }
        return try {
            val r = paymentService.createPayment(body.orderNo, body.channel, currentUserId())
            ResponseResult.success(r)
        } catch (e: PayConfigException) {
            ResponseResult.error(e.message ?: "支付配置错误")
        }
    }

    @GetMapping("/status/{orderNo}")
    fun status(@PathVariable orderNo: String): ResponseResult<Any> {
        return ResponseResult.success(paymentService.status(orderNo))
    }

    /** dev 演示：mock 通道确认支付（仅 pay.mock.enabled=true 时可用） */
    @PostMapping("/mock/confirm/{orderNo}")
    fun mockConfirm(@PathVariable orderNo: String): ResponseResult<Any> {
        return try {
            val out = paymentService.mockConfirm(orderNo, currentUserId())
            ResponseResult.success(mapOf("ack" to out.ack, "message" to out.message))
        } catch (e: PayConfigException) {
            ResponseResult.error(e.message ?: "mock 不可用")
        }
    }

    private fun currentUserId(): Long {
        val auth = SecurityContextHolder.getContext().authentication
            ?: throw IllegalStateException("未登录")
        return (auth.principal as CustomUserDetails).getUserId()
    }
}
