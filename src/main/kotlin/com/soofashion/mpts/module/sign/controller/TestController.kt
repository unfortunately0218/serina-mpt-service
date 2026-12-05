package com.soofashion.mpts.module.sign.controller

import com.soofashion.mpts.common.util.SkipSignCheck
import com.soofashion.mpts.common.vo.ResponseResult
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/sign/test")
class TestController {
    // 需要签名验证
    @GetMapping
    fun testGet(): ResponseEntity<ResponseResult<Any>> {
        return ResponseEntity.ok(
            ResponseResult.success("Get请求签名测试通过")
        )
    }

    // 需要签名验证
    @PostMapping
    fun testPost(): ResponseEntity<ResponseResult<Any>> {
        return ResponseEntity.ok(
            ResponseResult.success("Post请求签名测试通过")
        )
    }

    // 跳过签名
    @SkipSignCheck
    @GetMapping("/skip")
    fun testSkip(): ResponseEntity<ResponseResult<String>> {
        return ResponseEntity.ok(
            ResponseResult.success("跳过签名验证")
        )
    }
}