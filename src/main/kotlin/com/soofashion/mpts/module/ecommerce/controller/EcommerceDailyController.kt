package com.soofashion.mpts.module.ecommerce.controller

import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.mq.AsyncImportSubmitService
import com.soofashion.mpts.common.mq.AsyncImportTypes
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.ecommerce.entity.PddDailySalesEntity
import com.soofashion.mpts.module.ecommerce.entity.TmallDailySalesEntity
import com.soofashion.mpts.module.ecommerce.service.EcommerceDailyQueryService
import com.soofashion.mpts.module.user.security.CustomUserDetails
import org.slf4j.LoggerFactory
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import java.time.LocalDate

/**
 * 电商日销数据（天猫 / 拼多多）：分页查询、在线修改、Excel 批量导入。
 */
@RestController
@RequestMapping("/api/ecommerce")
class EcommerceDailyController(
    private val queryService: EcommerceDailyQueryService,
    private val asyncImportSubmitService: AsyncImportSubmitService
) {

    private val log = LoggerFactory.getLogger(EcommerceDailyController::class.java)

    @RequiresPermission("ecommerce:tmall-daily:view")
    @GetMapping("/tmall-daily/page")
    fun tmallPage(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) startDate: LocalDate?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) endDate: LocalDate?,
        @RequestParam(required = false) storeName: String?
    ): ResponseResult<Page<TmallDailySalesEntity>> {
        return try {
            ResponseResult.success(queryService.tmallPage(pageNum, pageSize, startDate, endDate, storeName))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询天猫日销数据失败")
        }
    }

    @OperationLog(module = "电商数据", action = "新建天猫日销数据")
    @RequiresPermission("ecommerce:tmall-daily:create")
    @PostMapping("/tmall-daily")
    fun tmallCreate(
        @RequestBody entity: TmallDailySalesEntity
    ): ResponseResult<TmallDailySalesEntity> {
        return try {
            ResponseResult.success(queryService.tmallCreate(entity))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "新建天猫日销数据失败")
        }
    }

    @OperationLog(module = "电商数据", action = "修改天猫日销数据")
    @RequiresPermission("ecommerce:tmall-daily:edit")
    @PutMapping("/tmall-daily/{id}")
    fun tmallUpdate(
        @PathVariable id: Long,
        @RequestBody entity: TmallDailySalesEntity
    ): ResponseResult<TmallDailySalesEntity> {
        return try {
            ResponseResult.success(queryService.tmallUpdate(id, entity))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "修改天猫日销数据失败")
        }
    }

    @OperationLog(module = "电商数据", action = "导入天猫日销数据")
    @RequiresPermission("ecommerce:tmall-daily:import")
    @PostMapping("/tmall-daily/import")
    fun tmallImport(@RequestParam("file") file: MultipartFile): ResponseResult<Long> {
        return try {
            if (file.isEmpty) return ResponseResult.error("请选择要导入的 Excel 文件")
            val taskId = asyncImportSubmitService.submit(
                AsyncImportTypes.TMALL_DAILY,
                mapOf("file" to file),
                currentUsername()
            )
            ResponseResult.success(taskId)
        } catch (e: Exception) {
            log.error("天猫日销数据导入提交失败", e)
            ResponseResult.error(e.message ?: "天猫日销数据导入失败")
        }
    }

    @RequiresPermission("ecommerce:pdd-daily:view")
    @GetMapping("/pdd-daily/page")
    fun pddPage(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) startDate: LocalDate?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) endDate: LocalDate?
    ): ResponseResult<Page<PddDailySalesEntity>> {
        return try {
            ResponseResult.success(queryService.pddPage(pageNum, pageSize, startDate, endDate))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询拼多多日销数据失败")
        }
    }

    @OperationLog(module = "电商数据", action = "新建拼多多日销数据")
    @RequiresPermission("ecommerce:pdd-daily:create")
    @PostMapping("/pdd-daily")
    fun pddCreate(
        @RequestBody entity: PddDailySalesEntity
    ): ResponseResult<PddDailySalesEntity> {
        return try {
            ResponseResult.success(queryService.pddCreate(entity))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "新建拼多多日销数据失败")
        }
    }

    @OperationLog(module = "电商数据", action = "修改拼多多日销数据")
    @RequiresPermission("ecommerce:pdd-daily:edit")
    @PutMapping("/pdd-daily/{id}")
    fun pddUpdate(
        @PathVariable id: Long,
        @RequestBody entity: PddDailySalesEntity
    ): ResponseResult<PddDailySalesEntity> {
        return try {
            ResponseResult.success(queryService.pddUpdate(id, entity))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "修改拼多多日销数据失败")
        }
    }

    @OperationLog(module = "电商数据", action = "导入拼多多日销数据")
    @RequiresPermission("ecommerce:pdd-daily:import")
    @PostMapping("/pdd-daily/import")
    fun pddImport(@RequestParam("file") file: MultipartFile): ResponseResult<Long> {
        return try {
            if (file.isEmpty) return ResponseResult.error("请选择要导入的 Excel 文件")
            val taskId = asyncImportSubmitService.submit(
                AsyncImportTypes.PDD_DAILY,
                mapOf("file" to file),
                currentUsername()
            )
            ResponseResult.success(taskId)
        } catch (e: Exception) {
            log.error("拼多多日销数据导入提交失败", e)
            ResponseResult.error(e.message ?: "拼多多日销数据导入失败")
        }
    }

    private fun currentUsername(): String {
        val auth = SecurityContextHolder.getContext().authentication ?: return "system"
        return (auth.principal as? CustomUserDetails)?.username ?: "system"
    }
}
