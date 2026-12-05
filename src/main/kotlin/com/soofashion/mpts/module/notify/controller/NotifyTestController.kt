package com.soofashion.mpts.module.notify.controller

import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.util.ContactUtil
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.ses.service.SesSenderService
import com.soofashion.mpts.module.sms.service.SmsSenderService
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.concurrent.ConcurrentHashMap

/**
 * 短信/邮件「测试发送」：真实渠道，不受 verify.log-only / sms.enabled / ses.enabled 开关影响。
 * 需要 system:config:write 权限；同一用户 5s 内只能发一次，避免刷屏。
 */
@RestController
@RequestMapping("/api/notify")
class NotifyTestController(
    private val smsSenderService: SmsSenderService,
    private val sesSenderService: SesSenderService
) {
    private val lastSent = ConcurrentHashMap<String, Long>()
    private val throttleMs = 5000L

    @RequiresPermission("system:config:write")
    @PostMapping("/test-sms")
    fun testSms(@RequestBody body: TestSendDTO): ResponseResult<String> {
        val target = body.target?.trim().orEmpty()
        if (!ContactUtil.isValidPhone(target)) {
            return ResponseResult.error("手机号格式不正确")
        }
        try {
            throttle()
            smsSenderService.sendLoginCode(target, "888888")
            return ResponseResult.success("短信已发送")
        } catch (e: Exception) {
            return ResponseResult.error(e.message ?: "短信发送失败")
        }
    }

    @RequiresPermission("system:config:write")
    @PostMapping("/test-email")
    fun testEmail(@RequestBody body: TestSendDTO): ResponseResult<String> {
        val target = body.target?.trim().orEmpty()
        if (!ContactUtil.isValidEmail(target)) {
            return ResponseResult.error("邮箱格式不正确")
        }
        try {
            throttle()
            sesSenderService.sendLoginCode(target, "888888")
            return ResponseResult.success("邮件已发送")
        } catch (e: Exception) {
            return ResponseResult.error(e.message ?: "邮件发送失败")
        }
    }

    private fun throttle() {
        val user = currentUsername()
        val now = System.currentTimeMillis()
        val last = lastSent[user] ?: 0L
        if (now - last < throttleMs) {
            throw RuntimeException("发送过于频繁，请 ${(throttleMs - (now - last)) / 1000 + 1} 秒后再试")
        }
        lastSent[user] = now
    }

    private fun currentUsername(): String {
        val auth = SecurityContextHolder.getContext().authentication ?: return "system"
        val principal = auth.principal
        return if (principal is org.springframework.security.core.userdetails.UserDetails) {
            principal.username
        } else "system"
    }
}

data class TestSendDTO(
    val target: String? = null
)
