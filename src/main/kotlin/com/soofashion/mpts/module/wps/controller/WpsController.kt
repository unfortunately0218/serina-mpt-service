package com.soofashion.mpts.module.wps.controller

import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.wps.dto.WpsDocItem
import com.soofashion.mpts.module.wps.dto.WpsDocRequest
import com.soofashion.mpts.module.wps.dto.WpsImportRequest
import com.soofashion.mpts.module.wps.dto.WpsImportResult
import com.soofashion.mpts.module.wps.dto.WpsPreview
import com.soofashion.mpts.module.wps.dto.WpsStatus
import com.soofashion.mpts.module.wps.service.WpsService
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.net.URI

/**
 * 金山文档补货在途：授权 / 配置表格 / 预览导入 三个独立权限。
 * 未配置 AppID/AppSecret 时前端不展示相关功能。
 */
@RestController
@RequestMapping("/api/wps")
class WpsController(
    private val wpsService: WpsService
) {

    /** 对接状态：授权模块、配置模块与断货页据此判断是否展示入口（登录即可读，不含券值） */
    @GetMapping("/status")
    fun status(request: HttpServletRequest): ResponseResult<WpsStatus> {
        return try {
            ResponseResult.success(wpsService.status(baseUrl(request)))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询金山文档状态失败")
        }
    }

    /** 授权金山文档：返回金山授权地址，浏览器跳转完成 OAuth2 */
    @RequiresPermission("inventory:stockout-forecast:wps-auth")
    @GetMapping("/auth-url")
    fun authUrl(
        request: HttpServletRequest,
        @RequestParam(required = false) redirect: String? = null
    ): ResponseResult<String> {
        return try {
            ResponseResult.success(wpsService.authUrl(baseUrl(request), redirect))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "生成授权地址失败")
        }
    }

    /** 金山文档 OAuth2 回调：无需登录/签名，校验 state 后换令牌并跳回前端 */
    @GetMapping("/callback")
    fun callback(
        request: HttpServletRequest,
        @RequestParam(required = false) code: String? = null,
        @RequestParam(required = false) state: String? = null,
        @RequestParam(required = false) error: String? = null,
        @RequestParam(name = "error_description", required = false) errorDescription: String? = null
    ): ResponseEntity<Void> {
        val target = wpsService.handleCallback(code, state, error ?: errorDescription, baseUrl(request))
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(target)).build()
    }

    /** 云盘文档列表：分享链接无法解析 file_token 时按名称选择 */
    @RequiresPermission("inventory:stockout-forecast:wps-doc")
    @GetMapping("/docs")
    fun docs(@RequestParam(required = false) keyword: String? = null): ResponseResult<List<WpsDocItem>> {
        return try {
            ResponseResult.success(wpsService.docs(keyword))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询金山文档列表失败")
        }
    }

    /** 保存补货表格：文档链接或文档ID，保存前校验表头可读 */
    @RequiresPermission("inventory:stockout-forecast:wps-doc")
    @OperationLog(module = "断货预估", action = "配置补货在途文档")
    @PostMapping("/doc")
    fun saveDoc(@RequestBody request: WpsDocRequest): ResponseResult<Boolean> {
        return try {
            wpsService.saveDoc(request)
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "保存补货文档失败")
        }
    }

    /** 预览表格：按条码 + 回货时间聚合，供选择回货时间后导入 */
    @RequiresPermission("inventory:stockout-forecast:wps-import")
    @GetMapping("/preview")
    fun preview(): ResponseResult<WpsPreview> {
        return try {
            ResponseResult.success(wpsService.preview())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "读取补货表格失败")
        }
    }

    /** 导入补货在途：arrivals 为空导入整表，否则仅替换所选回货日期 */
    @RequiresPermission("inventory:stockout-forecast:wps-import")
    @OperationLog(module = "断货预估", action = "导入补货在途")
    @PostMapping("/import")
    fun import(@RequestBody request: WpsImportRequest): ResponseResult<WpsImportResult> {
        return try {
            ResponseResult.success(wpsService.import(request, currentUsername()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "导入补货在途失败")
        }
    }

    private fun baseUrl(request: HttpServletRequest): String {
        val proto = request.getHeader("X-Forwarded-Proto")?.substringBefore(',')?.trim()
            ?.takeIf { it.isNotBlank() } ?: request.scheme
        val host = request.getHeader("X-Forwarded-Host")?.substringBefore(',')?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: request.getHeader("Host")?.takeIf { it.isNotBlank() }
            ?: request.serverName
        return "$proto://$host".trimEnd('/')
    }

    private fun currentUsername(): String {
        val auth = SecurityContextHolder.getContext().authentication ?: return "system"
        val principal = auth.principal
        return if (principal is org.springframework.security.core.userdetails.UserDetails) {
            principal.username
        } else "system"
    }
}
