package com.soofashion.mpts.module.aikucun.controller

import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.aikucun.config.AikucunConfigStore
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * 爱库存只读能力状态（供前端显隐）：仅登录即可，不校验管理员、不返回任何密钥。
 */
@RestController
@RequestMapping("/api/aikucun")
class AikucunStatusController(
    private val cfg: AikucunConfigStore
) {
    @GetMapping("/status")
    fun status(): ResponseResult<Map<String, Any>> {
        return ResponseResult.success(
            mapOf(
                "enabled" to cfg.enabled(),
                "configured" to cfg.isConfigured(),
                "env" to cfg.env()
            )
        )
    }
}
