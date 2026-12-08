package com.soofashion.mpts.common.config

import com.soofashion.mpts.common.util.WebTypeUtil
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.CorsConfigurationSource

/**
 * 跨域策略：开发环境放开，生产仅允许 app.hosts.*（环境变量/配置文件）与
 * sys_config 中 host.backend / host.frontend 配置的域名（两者合并），支持逗号分隔多个域名。
 *
 * 未配置任何域名时回退为放开（与原行为一致），避免配置缺失导致前端整体不可用。
 */
@Configuration
class CorsConfig(
    private val webTypeUtil: WebTypeUtil,
    @param:Value("\${spring.profiles.active}") private val profile: String
) {

    @Bean
    fun corsConfigurationSource(): CorsConfigurationSource = CorsConfigurationSource { request ->
        val config = CorsConfiguration()
        config.allowCredentials = true
        config.allowedMethods = listOf("*")
        config.allowedHeaders = listOf("*")
        config.maxAge = 3600L

        if (profile == "dev") {
            config.allowedOriginPatterns = listOf("*")
        } else {
            val origin = request.getHeader("Origin")
            when {
                !webTypeUtil.hasConfiguredHosts() -> config.allowedOriginPatterns = listOf("*")
                origin != null && webTypeUtil.isAllowedOrigin(origin) -> config.allowedOrigins = listOf(origin)
            }
        }
        config
    }
}
