package com.soofashion.mpts.common.config

import com.soofashion.mpts.common.util.JwtUtil
import com.soofashion.mpts.module.user.security.CustomUserDetailsService
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

@Component
class JwtAuthenticationFilter(
    private val jwtUtil: JwtUtil,
    private val customUserDetailsService: CustomUserDetailsService
) : OncePerRequestFilter() {

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain
    ) {
        // 1. 获取请求头 token
        val authHeader = request.getHeader("Authorization")
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            filterChain.doFilter(request, response)
            return
        }

        // 2. 解析 token
        val token = authHeader.substring(7)
        val username: String?
        try {
            username = jwtUtil.getUsernameFromToken(token)
        } catch (e: Exception) {
            // token 无效/过期：不直接写 401，清空认证上下文后继续过滤器链。
            // - permitAll 接口（如 /api/login/refresh，以 cookie 中的 refresh_token 为凭证）可正常放行；
            // - 需认证接口由 Spring Security 授权层经 authenticationEntryPoint 返回 401。
            SecurityContextHolder.clearContext()
            filterChain.doFilter(request, response)
            return
        }

        // 3. 验证用户信息（使用你的 CustomUserDetailsService）
        if (username != null && SecurityContextHolder.getContext().authentication == null) {
            val userDetails = customUserDetailsService.loadUserByUsername(username)

            // 4. 存入认证信息
            val authenticationToken = UsernamePasswordAuthenticationToken(
                userDetails,
                null,
                userDetails.authorities
            )
            authenticationToken.details = WebAuthenticationDetailsSource().buildDetails(request)
            SecurityContextHolder.getContext().setAuthentication(authenticationToken)
        }

        filterChain.doFilter(request, response)
    }
}
