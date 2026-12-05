package com.soofashion.mpts.module.payment.controller

import com.soofashion.mpts.common.util.SkipSignCheck
import com.soofashion.mpts.module.payment.channel.NotifyRequest
import com.soofashion.mpts.module.payment.service.PaymentService
import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * 渠道异步回调 / 同步返回。来自渠道服务器，无 JWT、无 app 签名：
 * SecurityConfig 已将路径 permitAll，方法上 @SkipSignCheck 跳过签名拦截器。
 */
@RestController
@RequestMapping("/api/pay")
class PayNotifyController(
    private val paymentService: PaymentService
) {

    /** 支付宝异步通知：成功须返回纯文本 success，否则 failure */
    @SkipSignCheck
    @PostMapping("/notify/alipay")
    fun alipayNotify(request: HttpServletRequest): String {
        val params = HashMap<String, String>()
        request.parameterMap.forEach { (k, v) -> params[k] = v.firstOrNull() ?: "" }
        val outcome = paymentService.handleNotify("alipay", NotifyRequest(emptyMap(), params, ""))
        return if (outcome.ack) "success" else "failure"
    }

    /** 微信异步通知：返回 application/json */
    @SkipSignCheck
    @PostMapping("/notify/wechat")
    fun wechatNotify(request: HttpServletRequest): Map<String, String> {
        val headers = HashMap<String, String>()
        headerNames(request).forEach { name ->
            headers[name.lowercase()] = request.getHeader(name) ?: ""
        }
        val body = request.inputStream.bufferedReader().use { it.readText() }
        val outcome = paymentService.handleNotify("wechat", NotifyRequest(headers, emptyMap(), body))
        return if (outcome.ack) {
            mapOf("code" to "SUCCESS", "message" to "成功")
        } else {
            mapOf("code" to "FAIL", "message" to outcome.message)
        }
    }

    /** 支付宝同步返回：仅展示，不做业务确认 */
    @SkipSignCheck
    @GetMapping("/return/alipay")
    fun alipayReturn(): Map<String, String> =
        mapOf("message" to "支付完成，可关闭页面返回商城")

    private fun headerNames(request: HttpServletRequest): List<String> {
        val names = request.headerNames ?: return emptyList()
        val list = ArrayList<String>()
        while (names.hasMoreElements()) list.add(names.nextElement())
        return list
    }
}
