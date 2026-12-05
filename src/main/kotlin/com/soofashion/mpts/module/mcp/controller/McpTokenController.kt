package com.soofashion.mpts.module.mcp.controller

import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.mcp.service.McpTokenService
import com.soofashion.mpts.module.user.security.CustomUserDetails
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * MCP 访问令牌管理：列表、新增、删除。
 * 完整令牌仅在新增时返回一次，之后只展示前缀。
 */
@RestController
@RequestMapping("/api/admin/mcp/tokens")
class McpTokenController(private val tokenService: McpTokenService) {

    @GetMapping
    @RequiresPermission("system:config:view")
    fun list(): ResponseResult<List<McpTokenService.TokenItem>> =
        ResponseResult.success(tokenService.list())

    @PostMapping
    @RequiresPermission("system:config:write")
    fun create(@RequestBody body: Map<String, String>): ResponseResult<McpTokenService.CreatedToken> {
        val name = body["name"] ?: return ResponseResult.error("令牌名称不能为空")
        val principal = SecurityContextHolder.getContext().authentication?.principal as? CustomUserDetails
        return ResponseResult.success(
            tokenService.create(name, principal?.getUserId(), principal?.username)
        )
    }

    @DeleteMapping("/{id}")
    @RequiresPermission("system:config:write")
    fun delete(@PathVariable id: Long): ResponseResult<Boolean> =
        ResponseResult.success(tokenService.delete(id))
}
