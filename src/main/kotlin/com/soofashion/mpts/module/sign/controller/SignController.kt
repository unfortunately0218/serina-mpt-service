package com.soofashion.mpts.module.sign.controller

import com.soofashion.mpts.common.util.SkipSignCheck
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.sign.service.AppSecretService
import com.soofashion.mpts.module.system.vo.AppSecretVO
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/sign")
class SignController(
    private val signService: AppSecretService
) {
    @SkipSignCheck
    @GetMapping("/key")
    fun getSignKey(): ResponseResult<AppSecretVO> {
        return ResponseResult.success(signService.generateSecretKey())
    }
}