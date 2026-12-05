package com.soofashion.mpts.module.system.controller

import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.system.entity.SysOperationLogEntity
import com.soofashion.mpts.module.system.service.OperationLogService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * 系统操作日志查询与页面访问埋点。
 * 查询需要 system:operation-log 权限；页面访问上报对所有已登录用户开放。
 */
@RestController
@RequestMapping("/api/admin/operation-logs")
class OperationLogController(
    private val operationLogService: OperationLogService
) {

    @RequiresPermission("system:operation-log:view")
    @GetMapping("/page")
    fun page(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) username: String? = null,
        @RequestParam(required = false) module: String? = null,
        @RequestParam(required = false) action: String? = null,
        @RequestParam(required = false) logType: String? = null,
        @RequestParam(required = false) status: Int? = null,
        @RequestParam(required = false) keyword: String? = null,
        @RequestParam(required = false) startDate: String? = null,
        @RequestParam(required = false) endDate: String? = null
    ): ResponseResult<Page<SysOperationLogEntity>> {
        return try {
            ResponseResult.success(
                operationLogService.page(
                    pageNum = pageNum,
                    pageSize = pageSize,
                    username = username,
                    module = module,
                    action = action,
                    logType = logType,
                    status = status,
                    keyword = keyword,
                    startDate = parseDate(startDate),
                    endDate = parseDate(endDate)
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询操作日志失败")
        }
    }

    @RequiresPermission("system:operation-log:view")
    @GetMapping("/modules")
    fun modules(): ResponseResult<List<String>> {
        return try {
            ResponseResult.success(operationLogService.modules())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询日志模块失败")
        }
    }

    @PostMapping("/page-view")
    fun pageView(@RequestBody body: PageViewDTO): ResponseResult<Boolean> {
        val path = body.path?.trim().orEmpty()
        if (path.isEmpty() || !path.startsWith("/") || path.length > 512) {
            return ResponseResult.error("页面路径不合法")
        }
        operationLogService.recordPageView(path, body.title?.trim()?.take(100))
        return ResponseResult.success(true)
    }

    data class PageViewDTO(
        val path: String? = null,
        val title: String? = null
    )

    private fun parseDate(text: String?): LocalDate? {
        if (text.isNullOrBlank()) return null
        return try {
            LocalDate.parse(text.trim())
        } catch (e: DateTimeParseException) {
            null
        }
    }

}
