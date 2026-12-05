package com.soofashion.mpts.module.order.controller

import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.mq.AsyncImportSubmitService
import com.soofashion.mpts.common.mq.AsyncImportTypes
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.order.dto.JstOrderImportSubmitRequest
import com.soofashion.mpts.module.order.dto.JstOrderPageVO
import com.soofashion.mpts.module.order.dto.JstOrderQueryRequest
import com.soofashion.mpts.module.order.service.JstOrderImportService
import com.soofashion.mpts.module.order.service.JstOrderQueryService
import com.soofashion.mpts.module.user.security.CustomUserDetails
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.*
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * 订单管理 - 聚水潭订单
 */
@RestController
@RequestMapping("/api/order/jst")
class JstOrderController(
    private val jstOrderQueryService: JstOrderQueryService,
    private val jstOrderImportService: JstOrderImportService,
    private val asyncImportSubmitService: AsyncImportSubmitService
) {

    /** 26 个维度任意组合筛选，分页返回 */
    @RequiresPermission("order:jst:view")
    @PostMapping("/page")
    fun page(@RequestBody request: JstOrderQueryRequest): ResponseResult<JstOrderPageVO> {
        return try {
            ResponseResult.success(jstOrderQueryService.page(request))
        } catch (e: IllegalArgumentException) {
            ResponseResult.error(e.message ?: "筛选条件不合法")
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询聚水潭订单失败")
        }
    }

    /** 平台站点 / 状态 / 店铺名称下拉选项 */
    @RequiresPermission("order:jst:view")
    @GetMapping("/options")
    fun options(): ResponseResult<Map<String, List<String>>> {
        return try {
            ResponseResult.success(jstOrderQueryService.filterOptions())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询筛选选项失败")
        }
    }

    /** 下载聚水潭订单导入模板 */
    @RequiresPermission("order:jst:import")
    @GetMapping("/import/template")
    fun template(): ResponseEntity<*> {
        return try {
            val file = jstOrderImportService.buildTemplate()
            val encoded = URLEncoder.encode(file.fileName, StandardCharsets.UTF_8).replace("+", "%20")
            ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''$encoded")
                .contentType(
                    MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                    )
                )
                .body(file.content)
        } catch (e: Exception) {
            ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ResponseResult.error<Any>(e.message ?: "生成聚水潭订单模板失败"))
        }
    }

    /**
     * 分片上传完成后提交异步导入任务。
     * 只传存储 key，不在 HTTP 线程再读 95MB 文件。
     *
     * 兼容两种传参：JSON 请求体 {"key":"...","fileName":"..."} 与 URL 查询参数 ?key=...&fileName=...
     * （历史前端版本发的是请求体，只声明 @RequestParam 会取不到参数直接 400）
     */
    @OperationLog(module = "订单管理", action = "聚水潭订单导入")
    @RequiresPermission("order:jst:import")
    @PostMapping("/import/task")
    fun submitImport(
        @RequestParam(value = "key", required = false) keyParam: String?,
        @RequestParam(value = "fileName", required = false) fileNameParam: String?,
        @RequestBody(required = false) body: JstOrderImportSubmitRequest?
    ): ResponseResult<Long> {
        return try {
            val key = body?.key?.takeIf { it.isNotBlank() }
                ?: keyParam?.takeIf { it.isNotBlank() }
                ?: return ResponseResult.error("缺少文件存储 key")
            val fileName = body?.fileName?.takeIf { it.isNotBlank() }
                ?: fileNameParam?.takeIf { it.isNotBlank() }
            val finalName = fileName ?: key.substringAfterLast('/')
            val taskId = asyncImportSubmitService.submitStored(
                AsyncImportTypes.JST_ORDER,
                key,
                finalName,
                currentUsername()
            )
            ResponseResult.success(taskId)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "提交聚水潭订单导入任务失败")
        }
    }

    /** 轮询导入任务 */
    @RequiresPermission("order:jst:view")
    @GetMapping("/import/tasks/{taskId}")
    fun task(@PathVariable taskId: Long): ResponseResult<Map<String, Any?>?> {
        return ResponseResult.success(jstOrderQueryService.findTask(taskId))
    }

    /** 最近导入任务 */
    @RequiresPermission("order:jst:view")
    @GetMapping("/import/tasks")
    fun tasks(@RequestParam(value = "limit", defaultValue = "10") limit: Int): ResponseResult<List<Map<String, Any?>>> {
        return ResponseResult.success(jstOrderQueryService.recentTasks(limit))
    }

    private fun currentUsername(): String {
        val principal = SecurityContextHolder.getContext()?.authentication?.principal
        return when (principal) {
            is CustomUserDetails -> principal.username
            is org.springframework.security.core.userdetails.UserDetails -> principal.username
            else -> "system"
        }
    }
}
