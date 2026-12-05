package com.soofashion.mpts.module.compass.controller

import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.mq.AsyncImportSubmitService
import com.soofashion.mpts.common.mq.AsyncImportTypes
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.compass.dto.VipActivityPlanGanttData
import com.soofashion.mpts.module.compass.dto.VipActivityPlanOptions
import com.soofashion.mpts.module.compass.dto.VipActivityPlanRemarkRequest
import com.soofashion.mpts.module.compass.entity.VipActivityPlanEntity
import com.soofashion.mpts.module.compass.service.VipActivityPlanService
import com.soofashion.mpts.module.user.security.CustomUserDetails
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
import org.springframework.web.multipart.MultipartFile
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 唯品会活动计划：管理（唯品会销售 > 活动计划）与甘特图（唯品会数据分析 > 活动计划甘特图）。
 */
@RestController
@RequestMapping("/api/compass/activity-plan")
class VipActivityPlanController(
    private val service: VipActivityPlanService,
    private val asyncImportSubmitService: AsyncImportSubmitService
) {

    private val dateFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    @RequiresPermission("compass:activity-plan:view")
    @GetMapping("/page")
    fun page(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) keyword: String? = null,
        @RequestParam(required = false) activityType: String? = null,
        @RequestParam(required = false) priceLevel: String? = null,
        // UPCOMING 未开始 / ONGOING 进行中 / ENDED 已结束
        @RequestParam(required = false) status: String? = null,
        @RequestParam(required = false) startDate: String? = null,
        @RequestParam(required = false) endDate: String? = null,
        @RequestParam(required = false) mainPlanIds: List<String>? = null,
        @RequestParam(required = false) subPlanIds: List<String>? = null
    ): ResponseResult<Page<VipActivityPlanEntity>> {
        return try {
            ResponseResult.success(
                service.page(
                    pageNum,
                    pageSize,
                    keyword,
                    activityType,
                    priceLevel,
                    parseDate(startDate),
                    parseDate(endDate),
                    mainPlanIds,
                    subPlanIds,
                    status
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询活动计划失败")
        }
    }

    @RequiresPermission("compass:activity-plan:view")
    @GetMapping("/options")
    fun options(): ResponseResult<VipActivityPlanOptions> {
        return try {
            ResponseResult.success(service.options())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载筛选项失败")
        }
    }

    /** 甘特图使用独立权限码，未开通活动计划管理权限的账号也可以查看 */
    @RequiresPermission("compass:analysis:activity-gantt:view")
    @GetMapping("/gantt")
    fun gantt(
        @RequestParam(required = false) keyword: String? = null,
        @RequestParam(required = false) activityType: String? = null,
        @RequestParam(required = false) priceLevel: String? = null,
        @RequestParam(required = false) startDate: String? = null,
        @RequestParam(required = false) endDate: String? = null,
        @RequestParam(required = false) mainPlanIds: List<String>? = null,
        @RequestParam(required = false) subPlanIds: List<String>? = null
    ): ResponseResult<VipActivityPlanGanttData> {
        return try {
            val options = service.options()
            ResponseResult.success(
                VipActivityPlanGanttData(
                    plans = service.listAll(
                        keyword,
                        activityType,
                        priceLevel,
                        parseDate(startDate),
                        parseDate(endDate),
                        mainPlanIds,
                        subPlanIds
                    ),
                    activityTypes = options.activityTypes,
                    priceLevels = options.priceLevels,
                    mainPlans = options.mainPlans,
                    subPlans = options.subPlans
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载活动计划甘特图失败")
        }
    }

    /** 导出甘特图 Excel：甘特图色块布局 + 活动明细两个 sheet */
    @RequiresPermission("compass:analysis:activity-gantt:export")
    @GetMapping("/gantt/export")
    fun exportGantt(
        @RequestParam(required = false) keyword: String? = null,
        @RequestParam(required = false) activityType: String? = null,
        @RequestParam(required = false) priceLevel: String? = null,
        @RequestParam(required = false) startDate: String? = null,
        @RequestParam(required = false) endDate: String? = null,
        @RequestParam(required = false) mainPlanIds: List<String>? = null,
        @RequestParam(required = false) subPlanIds: List<String>? = null
    ): ResponseEntity<*> {
        return try {
            val file = service.exportGantt(
                keyword,
                activityType,
                priceLevel,
                parseDate(startDate),
                parseDate(endDate),
                mainPlanIds,
                subPlanIds
            )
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
                .body(ResponseResult.error<Any>(e.message ?: "导出活动计划甘特图失败"))
        }
    }

    /** 导入模板下载：表头与导入解析字段一致 */
    @RequiresPermission("compass:activity-plan:import")
    @GetMapping("/import/template")
    fun importTemplate(): ResponseEntity<*> {
        return try {
            val file = service.buildImportTemplate()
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
                .body(ResponseResult.error<Any>(e.message ?: "生成导入模板失败"))
        }
    }

    @OperationLog(module = "活动计划", action = "导入活动计划")
    @RequiresPermission("compass:activity-plan:import")
    @PostMapping("/import")
    fun import(
        @RequestParam("file") file: MultipartFile
    ): ResponseResult<Long> {
        return try {
            if (file.isEmpty) return ResponseResult.error("请选择要导入的 Excel 文件")
            ResponseResult.success(
                asyncImportSubmitService.submit(
                    AsyncImportTypes.ACTIVITY_PLAN, mapOf("file" to file), currentUsername()
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "导入活动计划失败")
        }
    }

    private fun currentUsername(): String {
        val auth = SecurityContextHolder.getContext().authentication ?: return "system"
        return (auth.principal as? CustomUserDetails)?.username ?: "system"
    }

    @OperationLog(module = "活动计划", action = "新增活动计划")
    @RequiresPermission("compass:activity-plan:create")
    @PostMapping
    fun add(@RequestBody entity: VipActivityPlanEntity): ResponseResult<Long> {
        return try {
            ResponseResult.success(service.add(entity))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "新增活动计划失败")
        }
    }

    @OperationLog(module = "活动计划", action = "编辑活动计划")
    @RequiresPermission("compass:activity-plan:edit")
    @PutMapping
    fun update(@RequestBody entity: VipActivityPlanEntity): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(service.update(entity))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "编辑活动计划失败")
        }
    }

    @OperationLog(module = "活动计划", action = "编辑活动备注")
    @RequiresPermission("compass:activity-plan:edit")
    @PutMapping("/remark")
    fun updateRemark(@RequestBody request: VipActivityPlanRemarkRequest): ResponseResult<Boolean> {
        return try {
            val id = request.id ?: throw IllegalArgumentException("缺少ID")
            ResponseResult.success(service.updateRemark(id, request.remark))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "保存备注失败")
        }
    }

    @OperationLog(module = "活动计划", action = "删除活动计划")
    @RequiresPermission("compass:activity-plan:delete")
    @DeleteMapping("/{id}")
    fun delete(@PathVariable id: Long): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(service.delete(id))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "删除活动计划失败")
        }
    }

    private fun parseDate(text: String?): LocalDate? {
        if (text.isNullOrBlank()) return null
        return runCatching { LocalDate.parse(text.trim().take(10), dateFmt) }.getOrElse {
            throw IllegalArgumentException("日期格式非法（需 yyyy-MM-dd）：$text")
        }
    }
}