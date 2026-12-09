package com.soofashion.mpts.common.config

import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.user.security.CustomUserDetailsService
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.http.HttpStatus
import org.springframework.security.authentication.AuthenticationManager
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter
import tools.jackson.databind.ObjectMapper

@Configuration
@EnableWebSecurity
@Order(Ordered.HIGHEST_PRECEDENCE)
class SecurityConfig(
    private val customUserDetailsService: CustomUserDetailsService,
    private val jwtAuthenticationFilter: JwtAuthenticationFilter,
    private val objectMapper: ObjectMapper
) {
    /**
     * 认证管理器
     */
    @Bean
    fun authenticationManager(config: AuthenticationConfiguration): AuthenticationManager {
        return config.authenticationManager
    }

    /**
     * 核心安全配置（纯 JWT 无状态模式）
     */
    @Bean
    fun securityFilterChain(http: HttpSecurity): SecurityFilterChain {
        http
            .cors { }
            .csrf { it.disable() }
            // 允许同源 iframe 嵌入（资质 PDF 在线预览）
            .headers { it.frameOptions { fo -> fo.sameOrigin() } }
            .sessionManagement {
                it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) // JWT 必须无状态
            }
            .authorizeHttpRequests { auth ->
                auth
                    .requestMatchers("/api/sign/**").permitAll()
                    .requestMatchers("/api/login/**").permitAll()
                    .requestMatchers("/api/site/info").permitAll() // 站点公开信息（备案号等）
                    .requestMatchers("/uploads/**").permitAll() // 商品图片静态资源公开访问
                    .requestMatchers("/api/pay/notify/**").permitAll() // 支付渠道异步回调（无JWT，方法内@SkipSignCheck）
                    .requestMatchers("/api/pay/return/**").permitAll() // 支付同步跳转返回
                    .requestMatchers("/api/mcp", "/api/mcp/**").permitAll() // MCP 端点自行校验 Bearer 令牌
                    .requestMatchers("/api/wps/callback").permitAll() // 金山文档 OAuth2 回调（校验 state）
                    .requestMatchers("/error").permitAll() // 错误转发放行，避免 404/500 被鉴权改写成 401
                    .anyRequest().authenticated()
            }
            // JWT 过滤器放在账号密码过滤器之前
            .addFilterBefore(
                jwtAuthenticationFilter,
                UsernamePasswordAuthenticationFilter::class.java
            )
            .exceptionHandling {
                it.authenticationEntryPoint { _, resp, _ ->
                    resp.status = 401
                    resp.contentType = "application/json;charset=UTF-8"
                    resp.characterEncoding = "UTF-8"
                    resp.writer.write(objectMapper.writeValueAsString(
                        ResponseResult.build<Any>(HttpStatus.UNAUTHORIZED, msg = "请先登录")
                    ))
                }
                it.accessDeniedHandler { _, resp, _ ->
                    resp.status = 403
                    resp.contentType = "application/json;charset=UTF-8"
                    resp.characterEncoding = "UTF-8"
                    resp.writer.write(objectMapper.writeValueAsString(
                        ResponseResult.build<Any>(HttpStatus.FORBIDDEN, msg = "无权限访问")
                    ))
                }
            }
            // 注入你自己的用户服务
            .userDetailsService(customUserDetailsService)

        return http.build()
    }
}