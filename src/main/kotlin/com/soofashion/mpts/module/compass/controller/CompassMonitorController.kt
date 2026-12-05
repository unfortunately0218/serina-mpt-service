package com.soofashion.mpts.module.compass.controller

import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.compass.dto.MonitorBatchDetailView
import com.soofashion.mpts.module.compass.dto.MonitorBatchPayload
import com.soofashion.mpts.module.compass.dto.MonitorMsnView
import com.soofashion.mpts.module.compass.dto.MonitorStyleCodePayload
import com.soofashion.mpts.module.compass.dto.MonitorStyleCodeResolveResult
import com.soofashion.mpts.module.compass.dto.MonitorStyleOptionView
import com.soofashion.mpts.module.compass.dto.MonitorStyleView
import com.soofashion.mpts.module.compass.dto.MonitorTagPayload
import com.soofashion.mpts.module.compass.entity.CompassMonitorBatchEntity
import com.soofashion.mpts.module.compass.entity.CompassSkuSalesEntity
import com.soofashion.mpts.module.compass.service.CompassMonitorService
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * 罗盘款式批量监控（按 compass:style-monitor 权限码鉴权）。
 */
@RestController
@RequestMapping("/api/compass/monitor")
class CompassMonitorController(
    private val monitorService: CompassMonitorService
) {

    @RequiresPermission("compass:style-monitor:view")
    @GetMapping("/batches")
    fun pageBatches(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) keyword: String? = null
    ): ResponseResult<Page<CompassMonitorBatchEntity>> {
        return try {
            ResponseResult.success(monitorService.pageBatches(pageNum, pageSize, keyword))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询监控批次失败")
        }
    }

    @RequiresPermission("compass:style-monitor:view")
    @GetMapping("/batches/{id}")
    fun detail(@PathVariable("id") id: Long): ResponseResult<MonitorBatchDetailView> {
        return try {
            ResponseResult.success(monitorService.detail(id))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询监控批次详情失败")
        }
    }

    @OperationLog(module = "款式监控", action = "创建监控批次")
    @RequiresPermission("compass:style-monitor:create")
    @PostMapping("/batches")
    fun create(@RequestBody payload: MonitorBatchPayload): ResponseResult<Long> {
        return try {
            ResponseResult.success(monitorService.create(payload, currentUsername()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "创建监控批次失败")
        }
    }

    @OperationLog(module = "款式监控", action = "更新监控批次")
    @RequiresPermission("compass:style-monitor:edit")
    @PutMapping("/batches/{id}")
    fun update(
        @PathVariable("id") id: Long,
        @RequestBody payload: MonitorBatchPayload
    ): ResponseResult<Unit> {
        return try {
            monitorService.update(id, payload)
            ResponseResult.success(Unit)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "更新监控批次失败")
        }
    }

    @OperationLog(module = "款式监控", action = "删除监控批次")
    @RequiresPermission("compass:style-monitor:delete")
    @DeleteMapping("/batches/{id}")
    fun delete(@PathVariable("id") id: Long): ResponseResult<Unit> {
        return try {
            monitorService.delete(id)
            ResponseResult.success(Unit)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "删除监控批次失败")
        }
    }

    @OperationLog(module = "款式监控", action = "重新计算监控批次")
    @RequiresPermission("compass:style-monitor:edit")
    @PostMapping("/batches/{id}/recalculate")
    fun recalculate(@PathVariable("id") id: Long): ResponseResult<Unit> {
        return try {
            monitorService.recalculate(id)
            ResponseResult.success(Unit)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "重新计算监控批次失败")
        }
    }

    @OperationLog(module = "款式监控", action = "停止监控批次")
    @RequiresPermission("compass:style-monitor:edit")
    @PostMapping("/batches/{id}/stop")
    fun stop(@PathVariable("id") id: Long): ResponseResult<Unit> {
        return try {
            monitorService.stop(id)
            ResponseResult.success(Unit)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "停止监控失败")
        }
    }

    @OperationLog(module = "款式监控", action = "恢复监控批次")
    @RequiresPermission("compass:style-monitor:edit")
    @PostMapping("/batches/{id}/resume")
    fun resume(@PathVariable("id") id: Long): ResponseResult<Unit> {
        return try {
            monitorService.resume(id)
            ResponseResult.success(Unit)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "恢复监控失败")
        }
    }

    @RequiresPermission("compass:style-monitor:view")
    @GetMapping("/batches/{id}/selection")
    fun selectedStyles(@PathVariable("id") id: Long): ResponseResult<List<MonitorStyleOptionView>> {
        return try {
            ResponseResult.success(monitorService.selectedStyles(id))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询已选款式失败")
        }
    }

    @RequiresPermission("compass:style-monitor:view")
    @GetMapping("/style-options")
    fun pageStyleOptions(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) keyword: String? = null,
        @RequestParam(required = false) category: String? = null
    ): ResponseResult<Page<MonitorStyleOptionView>> {
        return try {
            ResponseResult.success(monitorService.pageStyleOptions(pageNum, pageSize, keyword, category))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询款式候选失败")
        }
    }

    @RequiresPermission("compass:style-monitor:view")
    @GetMapping("/style-option-categories")
    fun styleOptionCategories(): ResponseResult<List<String>> {
        return try {
            ResponseResult.success(monitorService.optionCategories())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询款式分类失败")
        }
    }

    /** 批量添加：按货号或款号解析成款式 */
    @RequiresPermission("compass:style-monitor:view")
    @PostMapping("/style-options/resolve")
    fun resolveStyleCodes(
        @RequestBody payload: MonitorStyleCodePayload
    ): ResponseResult<MonitorStyleCodeResolveResult> {
        return try {
            ResponseResult.success(monitorService.resolveStyleCodes(payload.codes))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "解析货号/款号失败")
        }
    }

    @RequiresPermission("compass:style-monitor:view")
    @GetMapping("/batches/{id}/styles")
    fun pageStyles(
        @PathVariable("id") id: Long,
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) keyword: String? = null,
        @RequestParam(required = false) category: String? = null,
        @RequestParam(required = false) tag: String? = null,
        @RequestParam(required = false) focus: String? = null,
        @RequestParam(required = false) stockStatus: String? = null,
        @RequestParam(required = false) sortBy: String? = null,
        @RequestParam(required = false) sortOrder: String? = null,
        @RequestParam(defaultValue = "14") warnDays: Int = 14,
        @RequestParam(required = false) osns: String? = null,
        @RequestParam(required = false) msns: String? = null
    ): ResponseResult<Page<MonitorStyleView>> {
        return try {
            ResponseResult.success(
                monitorService.pageStyles(
                    id, pageNum, pageSize, keyword, category, tag, focus,
                    stockStatus, sortBy, sortOrder, warnDays,
                    parseCodes(osns), parseCodes(msns)
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询款式监控列表失败")
        }
    }

    /** 货号列表模式：按货号聚合批次所选款式的监控数据 */
    @RequiresPermission("compass:style-monitor:view")
    @GetMapping("/batches/{id}/msns")
    fun pageMsns(
        @PathVariable("id") id: Long,
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) keyword: String? = null,
        @RequestParam(required = false) category: String? = null,
        @RequestParam(required = false) focus: String? = null,
        @RequestParam(required = false) stockStatus: String? = null,
        @RequestParam(required = false) sortBy: String? = null,
        @RequestParam(required = false) sortOrder: String? = null,
        @RequestParam(defaultValue = "14") warnDays: Int = 14,
        @RequestParam(required = false) osns: String? = null,
        @RequestParam(required = false) msns: String? = null
    ): ResponseResult<Page<MonitorMsnView>> {
        return try {
            ResponseResult.success(
                monitorService.pageMsns(
                    id, pageNum, pageSize, keyword, category, focus,
                    stockStatus, sortBy, sortOrder, warnDays,
                    parseCodes(osns), parseCodes(msns)
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询货号监控列表失败")
        }
    }

    /** 导出 Excel：同一 sheet 内包含销售/库存/优化建议汇总与款式明细 */
    @RequiresPermission("compass:style-monitor:export")
    @GetMapping("/batches/{id}/export")
    fun export(
        @PathVariable("id") id: Long,
        @RequestParam(defaultValue = "14") warnDays: Int = 14
    ): ResponseEntity<*> {
        return try {
            val file = monitorService.export(id, warnDays)
            val encoded = URLEncoder.encode(file.fileName, StandardCharsets.UTF_8)
                .replace("+", "%20")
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
                .body(ResponseResult.error<Any>(e.message ?: "导出款式监控数据失败"))
        }
    }

    @RequiresPermission("compass:style-monitor:view")
    @GetMapping("/batches/{id}/styles/sales")
    fun styleSales(
        @PathVariable("id") id: Long,
        @RequestParam("osn") osn: String,
        @RequestParam(value = "msn", required = false) msn: String? = null
    ): ResponseResult<List<CompassSkuSalesEntity>> {
        return try {
            ResponseResult.success(monitorService.styleSales(id, osn, msn))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询款式销售明细失败")
        }
    }

    @OperationLog(module = "款式监控", action = "保存款式标签")
    @RequiresPermission("compass:style-monitor:edit")
    @PutMapping("/batches/{id}/styles/tags")
    fun saveTags(
        @PathVariable("id") id: Long,
        @RequestBody payload: MonitorTagPayload
    ): ResponseResult<List<String>> {
        return try {
            ResponseResult.success(monitorService.saveManualTags(id, payload, currentUsername()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "保存款式标签失败")
        }
    }

    private fun currentUsername(): String {
        val auth = SecurityContextHolder.getContext().authentication ?: return "system"
        val principal = auth.principal
        return if (principal is org.springframework.security.core.userdetails.UserDetails) {
            principal.username
        } else "system"
    }

    /** 批量货号/款号：逗号分隔，去空去重 */
    private fun parseCodes(text: String?): List<String>? =
        text?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.distinct()
            ?.takeIf { it.isNotEmpty() }
}
