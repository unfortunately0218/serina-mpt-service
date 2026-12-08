package com.soofashion.mpts.common.config

import com.soofashion.mpts.module.system.service.SysConfigService
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.CorsConfigurationSource

/**
 * 跨域策略：开发环境放开，生产仅允许 sys_config 中 host.backend / host.frontend 配置的域名。
 *
 * host.* 未配置时回退为放开（与原行为一致），避免配置缺失导致前端整体不可用。
 */
@Configuration
class CorsConfig(
    private val sysConfigService: SysConfigService,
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
            val trusted = trustedHosts()
            when {
                trusted.isEmpty() -> config.allowedOriginPatterns = listOf("*")
                origin != null && hostOf(origin) in trusted -> config.allowedOrigins = listOf(origin)
            }
        }
        config
    }

    private fun trustedHosts(): Set<String> {
        val hosts = mutableSetOf<String>()
        listOf("host.backend", "host.frontend").forEach { key ->
            hostOf(sysConfigService.getValue(key)).takeIf { it.isNotEmpty() }?.let(hosts::add)
        }
        return hosts
    }

    private fun hostOf(raw: String?): String =
        raw.orEmpty().trim().lowercase()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore('/')
            .substringBefore(':')
}
