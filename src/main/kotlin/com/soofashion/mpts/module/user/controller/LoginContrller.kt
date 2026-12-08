package com.soofashion.mpts.module.user.controller

import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.user.dto.LoginByCodeDTO
import com.soofashion.mpts.module.user.dto.LoginByPasswordDTO
import com.soofashion.mpts.module.user.dto.SendVerifyCodeDTO
import com.soofashion.mpts.module.user.service.LoginCapabilitiesService
import com.soofashion.mpts.module.user.service.LoginService
import com.soofashion.mpts.module.user.vo.LoginTokenVo
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/login")
class LoginContrller(
    private val loginService: LoginService,
    private val loginCapabilitiesService: LoginCapabilitiesService
) {
    /**
     * 登录页能力开关：验证码登录是否可用（短信/邮件渠道是否就绪）
     */
    @GetMapping("/capabilities")
    fun capabilities(): ResponseResult<LoginCapabilitiesService.Capabilities> {
        return ResponseResult.success(loginCapabilitiesService.getCapabilities())
    }

    @GetMapping("/key")
    fun getRsaKey(): ResponseResult<String> {
        return ResponseResult.success(
            loginService.getPublicKey()
        )
    }

    @PostMapping("/pwd")
    fun loginByPwd(
        @RequestBody loginRequest: LoginByPasswordDTO,
        request: HttpServletRequest,
        response: HttpServletResponse
    ): ResponseResult<LoginTokenVo> {
        return try {
            // 登录
            val origin = request.getHeader("origin")
            val loginVo =  loginService.loginByPwd(
                loginRequest.account, loginRequest.password, loginRequest.encryptAesKey, loginRequest.rsaKey,
                origin
            )

            // 设置刷新令牌到cookie
            loginService.setTokenCookie(loginVo, response)

            // 返回结果
            ResponseResult.success(loginVo)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "登录失败")
        }
    }

    @PostMapping("/code/send")
    fun sendCode(@RequestBody request: SendVerifyCodeDTO): ResponseResult<com.soofashion.mpts.module.user.vo.SendCodeVO> {
        return try {
            // 返回结果
            ResponseResult.success(
                loginService.sendCode(request.contactId, request.encryptAesKey, request.rsaKey)
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "发送失败")
        }
    }

    @PostMapping("/code")
    fun loginByCode(
        @RequestBody loginRequest: LoginByCodeDTO,
        request: HttpServletRequest,
        response: HttpServletResponse
    ): ResponseResult<LoginTokenVo> {
        return try {
            // 登录
            val origin = request.getHeader("origin")
            val loginVo = loginService.loginByCode(
                loginRequest.id, loginRequest.code, loginRequest.encryptAesKey,
                loginRequest.rsaKey, origin
            )

            // 设置刷新令牌到cookie
            loginService.setTokenCookie(loginVo, response)

            // 返回结果
            ResponseResult.success(loginVo)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "登录失败")
        }
    }

    @GetMapping("/refresh")
    fun refreshToken(
        request: HttpServletRequest,
        response: HttpServletResponse
    ): ResponseResult<LoginTokenVo> {
        return try {
            // 获取刷新令牌（无任何 cookie 时 getCookies 为 null）
            val cookie = request.cookies?.find { it.name == "refresh_token" }
            if (cookie == null) {
                throw RuntimeException("登录状态已失效，请重新登录")
            }

            // 刷新令牌
            val loginVo = loginService.refreshToken(cookie.value)

            // 设置刷新令牌到cookie
            loginService.setTokenCookie(loginVo, response)

            // 返回结果
            ResponseResult.success(loginVo)
        } catch (e: Exception) {
            // 刷新令牌失效属于会话过期，统一返回 401，前端据此跳登录而不是 500
            ResponseResult.build(HttpStatus.UNAUTHORIZED, msg = e.message ?: "登录状态已失效，请重新登录")
        }
    }

    @OperationLog(module = "认证", action = "退出登录")
    @GetMapping("/logout")
    fun logout(response: HttpServletResponse): ResponseResult<Boolean> {
        loginService.clearTokenCookie(response)
        return ResponseResult.success(true)
    }
}