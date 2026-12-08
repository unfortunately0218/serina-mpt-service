package com.soofashion.mpts.common.util

import com.soofashion.mpts.module.system.service.SysConfigService
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

@Component
class WebTypeUtil(
    private val sysConfigService: SysConfigService,
    @param:Value("\${app.hosts.frontend:}") private val frontendHostsProp: String,
    @param:Value("\${app.hosts.backend:}") private val backendHostsProp: String
) {
    @Value($$"${spring.profiles.active}")
    private lateinit var profile: String

    fun getBackendHost(): String = backendHosts().firstOrNull().orEmpty()

    fun getFrontendHost(): String = frontendHosts().firstOrNull().orEmpty()

    fun hasConfiguredHosts(): Boolean = frontendHosts().isNotEmpty() || backendHosts().isNotEmpty()

    fun getWebType(origin: String?): String =
        classifyOrigin(origin, backendHosts(), frontendHosts(), profile == "dev")

    fun isAllowedOrigin(origin: String?): Boolean =
        try {
            getWebType(origin)
            true
        } catch (_: RuntimeException) {
            false
        }

    fun isBackend(origin: String?): Boolean {
        return getWebType(origin) == "backend"
    }

    // 环境变量/配置文件（APP_HOSTS_FRONTEND 等）优先，支持逗号分隔多域名；未配置时回退 sys_config
    private fun frontendHosts(): Set<String> =
        splitHosts(frontendHostsProp.ifBlank { sysConfigService.getValue("host.frontend") })

    private fun backendHosts(): Set<String> =
        splitHosts(backendHostsProp.ifBlank { sysConfigService.getValue("host.backend") })

    companion object {
        fun splitHosts(raw: String?): Set<String> =
            raw.orEmpty().split(',', ';', '\n').map(::normalizeHost).filter { it.isNotEmpty() }.toSet()

        fun normalizeHost(raw: String?): String =
            raw.orEmpty().trim().lowercase()
                .removePrefix("https://")
                .removePrefix("http://")
                .substringBefore('/')
                .substringBefore(':')

        fun classifyOrigin(
            origin: String?,
            allowedBackend: Set<String>,
            allowedFrontend: Set<String>,
            isDev: Boolean
        ): String {
            if (isDev) return "backend"
            // 非浏览器客户端可能不带 Origin；此类请求仍需通过 X-Header 校验与 JWT 鉴权
            val host = normalizeHost(origin)
            if (host.isEmpty()) return "backend"
            // 未配置任何来源域名时不限制 Origin
            if (allowedBackend.isEmpty() && allowedFrontend.isEmpty()) return "backend"
            // 精确匹配主机名：旧实现用 contains，父域名/子串会被误判为合法来源
            return when {
                host in allowedBackend -> "backend"
                host in allowedFrontend -> "frontend"
                else -> throw RuntimeException("非法来源")
            }
        }
    }
}
