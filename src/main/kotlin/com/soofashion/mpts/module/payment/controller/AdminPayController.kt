package com.soofashion.mpts.module.payment.controller

import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.payment.config.PayConfigInitializer
import com.soofashion.mpts.module.payment.service.PaymentService
import com.soofashion.mpts.module.system.service.SysConfigService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * 管理端支付配置 / 主动查单。读取需要 system:config:view，写入需要 system:config:write。
 */
@RestController
class AdminPayController(
    private val sysConfigService: SysConfigService,
    private val paymentService: PaymentService
) {

    companion object {
        /** 敏感 key 需脱敏 */
        val SENSITIVE = setOf(
            "pay.alipay.private_key", "pay.alipay.public_key",
            "pay.wechat.api_v3_key", "pay.wechat.private_key", "pay.wechat.cert_serial_no"
        )
    }

    @RequiresPermission("system:config:view")
    @GetMapping("/api/admin/payment/config")
    fun getConfig(): ResponseResult<Map<String, String>> {
        val result = LinkedHashMap<String, String>()
        PayConfigInitializer.DEFAULTS.keys.forEach { key ->
            val v = sysConfigService.getValue(key)
            result[key] = if (key in SENSITIVE) mask(v) else v
        }
        return ResponseResult.success(result)
    }

    @OperationLog(module = "系统配置", action = "更新支付配置")
    @RequiresPermission("system:config:write")
    @PutMapping("/api/admin/payment/config")
    fun putConfig(@RequestBody body: Map<String, String>): ResponseResult<Boolean> {
        body.forEach { (key, value) ->
            if (key !in PayConfigInitializer.DEFAULTS) return ResponseResult.error("非法配置项: $key")
            sysConfigService.setValue(key, value.trim())
            sysConfigService.refreshCache(key)
        }
        return ResponseResult.success(true)
    }

    @OperationLog(module = "系统配置", action = "主动查单")
    @RequiresPermission("system:config:view")
    /** 主动查单兜底对账 */
    @PostMapping("/api/admin/pay/query/{orderNo}")
    fun query(@PathVariable orderNo: String): ResponseResult<Map<String, Any>> {
        val out = paymentService.activeQuery(orderNo)
        return ResponseResult.success(mapOf("ack" to out.ack, "message" to out.message))
    }

    private fun mask(v: String): String {
        if (v.isBlank()) return ""
        if (v.length <= 8) return "****"
        return v.take(6) + "****" + v.takeLast(4)
    }

}
