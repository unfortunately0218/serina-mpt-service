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
        val host = origin?.replace("http://", "")?.replace("https://", "")?.trim() ?: ""
        val backendHost = getBackendHost().trim()
        val frontendHost = getFrontendHost().trim()
        // 未配置任何来源域名时不限制 Origin（不拿空串做 contains，避免误判）
        if (backendHost.isEmpty() && frontendHost.isEmpty()) return "backend"
        return when {
            backendHost.isNotEmpty() && backendHost.contains(host) -> "backend"
            frontendHost.isNotEmpty() && frontendHost.contains(host) -> "frontend"
            else -> throw RuntimeException("非法来源")
        }
    }

    fun isBackend(origin: String?): Boolean {
        return getWebType(origin) == "backend"
    }
}