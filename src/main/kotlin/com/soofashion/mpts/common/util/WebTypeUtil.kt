package com.soofashion.mpts.common.util

import com.soofashion.mpts.module.system.service.SysConfigService
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

@Component
class WebTypeUtil(private val sysConfigService: SysConfigService) {
    @Value($$"${spring.profiles.active}")
    private lateinit var profile: String

    fun getBackendHost(): String {
        return sysConfigService.getValue("host.backend")
    }

    fun getFrontendHost(): String {
        return sysConfigService.getValue("host.frontend")
    }

    fun getWebType(origin: String?): String {
        if (profile == "dev") return "backend"
        // 非浏览器客户端可能不带 Origin；此类请求仍需通过 X-Header 校验与 JWT 鉴权
        val host = normalizeHost(origin)
        if (host.isEmpty()) return "backend"
        val backendHost = normalizeHost(getBackendHost())
        val frontendHost = normalizeHost(getFrontendHost())
        // 未配置任何来源域名时不限制 Origin
        if (backendHost.isEmpty() && frontendHost.isEmpty()) return "backend"
        // 精确匹配主机名：旧实现用 contains，父域名/子串会被误判为合法来源
        return when {
            backendHost.isNotEmpty() && host == backendHost -> "backend"
            frontendHost.isNotEmpty() && host == frontendHost -> "frontend"
            else -> throw RuntimeException("非法来源")
        }
    }

    private fun normalizeHost(raw: String?): String =
        raw.orEmpty().trim().lowercase()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore('/')
            .substringBefore(':')

    fun isBackend(origin: String?): Boolean {
        return getWebType(origin) == "backend"
    }
}