package com.soofashion.mpts.module.mcp.controller

import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.mcp.service.McpTokenService
import com.soofashion.mpts.module.mcp.service.McpToolService
import com.soofashion.mpts.module.system.service.SysConfigService
import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * MCP 接入信息（管理端展示，只读）
 *
 * 地址由服务端生成：优先取 sys_config 的 mcp.public-url，未配置时按当前请求推导，
 * 后台只负责展示与复制，避免填错。
 */
@RestController
@RequestMapping("/api/admin/mcp")
class McpAdminController(
    private val sysConfigService: SysConfigService,
    private val toolService: McpToolService,
    private val request: HttpServletRequest
) {

    @GetMapping("/info")
    @RequiresPermission("system:config:view")
    fun info(): ResponseResult<McpInfo> {
        val configured = sysConfigService.getValue("mcp.public-url").trim()
        val url = configured.trimEnd('/').ifEmpty { "${baseUrl(request)}/api/mcp" }
        return ResponseResult.success(
            McpInfo(
                url = url,
                authHeader = "${McpTokenService.AUTH_HEADER}: Bearer <token>",
                protocolVersion = LATEST_PROTOCOL,
                tools = toolService.listMeta().map {
                    McpToolItem(name = it.name, description = it.description)
                }
            )
        )
    }

    data class McpInfo(
        val url: String,
        val authHeader: String,
        val protocolVersion: String,
        val tools: List<McpToolItem>
    )

    data class McpToolItem(
        val name: String,
        val description: String
    )

    private fun baseUrl(request: HttpServletRequest): String {
        val forwardedProto = request.getHeader("X-Forwarded-Proto")?.substringBefore(',')?.trim()
        val forwardedHost = request.getHeader("X-Forwarded-Host")?.substringBefore(',')?.trim()
        val scheme = forwardedProto?.takeIf { it.isNotEmpty() } ?: request.scheme
        val host = forwardedHost?.takeIf { it.isNotEmpty() }
            ?: request.getHeader("Host")?.trim()
            ?: "${request.serverName}:${request.serverPort}"
        return "$scheme://$host${request.contextPath}"
    }

    companion object {
        private const val LATEST_PROTOCOL = "2025-06-18"
    }
}
