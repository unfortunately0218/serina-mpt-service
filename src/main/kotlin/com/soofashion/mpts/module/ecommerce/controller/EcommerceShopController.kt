package com.soofashion.mpts.module.ecommerce.controller

import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.mq.AsyncImportSubmitService
import com.soofashion.mpts.common.mq.AsyncImportTypes
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.ecommerce.dto.EcommerceBuiltinShopCodeRequest
import com.soofashion.mpts.module.ecommerce.dto.EcommerceDailyReportResponse
import com.soofashion.mpts.module.ecommerce.dto.EcommerceImportResult
import com.soofashion.mpts.module.ecommerce.dto.EcommerceShopOption
import com.soofashion.mpts.module.ecommerce.dto.EcommerceShopDailyQuickSaveRequest
import com.soofashion.mpts.module.ecommerce.dto.EcommerceShopSaveRequest
import com.soofashion.mpts.module.ecommerce.dto.EcommerceShopTargetQuickSaveRequest
import com.soofashion.mpts.module.ecommerce.dto.EcommerceShopTargetRow
import com.soofashion.mpts.module.ecommerce.dto.EcommerceShopTargetSaveRequest
import com.soofashion.mpts.module.ecommerce.dto.EcommerceShopYearTargetSaveRequest
import com.soofashion.mpts.module.ecommerce.entity.EcommerceShopDailyEntity
import com.soofashion.mpts.module.ecommerce.service.EcommerceDailyReportService
import com.soofashion.mpts.module.ecommerce.service.EcommerceShopDailyImportService
import com.soofashion.mpts.module.ecommerce.service.EcommerceShopDailyService
import com.soofashion.mpts.module.ecommerce.service.EcommerceShopService
import com.soofashion.mpts.module.ecommerce.service.EcommerceShopTargetService
import com.soofashion.mpts.module.ecommerce.service.EcommerceShopYearTargetService
import com.soofashion.mpts.module.user.security.CustomUserDetails
import org.slf4j.LoggerFactory
import org.springframework.format.annotation.DateTimeFormat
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
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/**
 * 电商店铺：店铺编辑（内置只读 + 自定义增删改）、其他平台店铺日销、店铺月度目标。
 */
@RestController
@RequestMapping("/api/ecommerce")
class EcommerceShopController(
    private val shopService: EcommerceShopService,
    private val dailyService: EcommerceShopDailyService,
    private val dailyImportService: EcommerceShopDailyImportService,
    private val targetService: EcommerceShopTargetService,
    private val yearTargetService: EcommerceShopYearTargetService,
    private val dailyReportService: EcommerceDailyReportService,
    private val asyncImportSubmitService: AsyncImportSubmitService
) {

    private val log = LoggerFactory.getLogger(EcommerceShopController::class.java)
    private val monthFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM")

    @RequiresPermission(
        "ecommerce:shop-edit:view",
        "ecommerce:shop-daily:view",
        "ecommerce:shop-target:view",
        "ecommerce:shop-year-target:view"
    )
    @GetMapping("/shops")
    fun shops(): ResponseResult<List<EcommerceShopOption>> {
        return try {
            ResponseResult.success(shopService.list())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询店铺失败")
        }
    }

    @OperationLog(module = "电商数据", action = "新增自定义店铺")
    @RequiresPermission("ecommerce:shop-edit:create")
    @PostMapping("/shops")
    fun createShop(@RequestBody request: EcommerceShopSaveRequest): ResponseResult<EcommerceShopOption> {
        return try {
            ResponseResult.success(shopService.create(request))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "新增店铺失败")
        }
    }

    @OperationLog(module = "电商数据", action = "编辑自定义店铺")
    @RequiresPermission("ecommerce:shop-edit:edit")
    @PutMapping("/shops/{id}")
    fun updateShop(
        @PathVariable id: Long,
        @RequestBody request: EcommerceShopSaveRequest
    ): ResponseResult<EcommerceShopOption> {
        return try {
            ResponseResult.success(shopService.update(id, request))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "编辑店铺失败")
        }
    }

    @OperationLog(module = "电商数据", action = "编辑内置店铺代号")
    @RequiresPermission("ecommerce:shop-edit:edit")
    @PutMapping("/shops/builtin-code")
    fun updateBuiltinShopCode(
        @RequestBody request: EcommerceBuiltinShopCodeRequest
    ): ResponseResult<EcommerceShopOption> {
        return try {
            ResponseResult.success(shopService.updateBuiltinCode(request))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "编辑店铺代号失败")
        }
    }

    @OperationLog(module = "电商数据", action = "删除自定义店铺")
    @RequiresPermission("ecommerce:shop-edit:delete")
    @DeleteMapping("/shops/{id}")
    fun deleteShop(@PathVariable id: Long): ResponseResult<Unit> {
        return try {
            shopService.delete(id)
            ResponseResult.success(Unit)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "删除店铺失败")
        }
    }

    @RequiresPermission("ecommerce:shop-daily:view")
    @GetMapping("/shop-daily/page")
    fun dailyPage(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) startDate: LocalDate?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) endDate: LocalDate?,
        @RequestParam(required = false) shopKey: String?
    ): ResponseResult<Page<EcommerceShopDailyEntity>> {
        return try {
            ResponseResult.success(dailyService.page(pageNum, pageSize, startDate, endDate, shopKey))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询店铺日销数据失败")
        }
    }

    @OperationLog(module = "电商数据", action = "新建店铺日销数据")
    @RequiresPermission("ecommerce:shop-daily:create")
    @PostMapping("/shop-daily")
    fun dailyCreate(
        @RequestBody entity: EcommerceShopDailyEntity
    ): ResponseResult<EcommerceShopDailyEntity> {
        return try {
            ResponseResult.success(dailyService.create(entity))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "新建店铺日销数据失败")
        }
    }

    @OperationLog(module = "电商数据", action = "修改店铺日销数据")
    @RequiresPermission("ecommerce:shop-daily:edit")
    @PutMapping("/shop-daily/{id}")
    fun dailyUpdate(
        @PathVariable id: Long,
        @RequestBody entity: EcommerceShopDailyEntity
    ): ResponseResult<EcommerceShopDailyEntity> {
        return try {
            ResponseResult.success(dailyService.update(id, entity))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "修改店铺日销数据失败")
        }
    }

    @OperationLog(module = "电商数据", action = "删除店铺日销数据")
    @RequiresPermission("ecommerce:shop-daily:delete")
    @DeleteMapping("/shop-daily/{id}")
    fun dailyDelete(@PathVariable id: Long): ResponseResult<Unit> {
        return try {
            dailyService.delete(id)
            ResponseResult.success(Unit)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "删除店铺日销数据失败")
        }
    }

    @OperationLog(module = "电商数据", action = "日报表快捷修改店铺日销")
    @RequiresPermission("ecommerce:daily-report:edit", "ecommerce:shop-daily:edit")
    @PostMapping("/shop-daily/quick-save")
    fun dailyQuickSave(
        @RequestBody request: EcommerceShopDailyQuickSaveRequest
    ): ResponseResult<EcommerceShopDailyEntity> {
        return try {
            ResponseResult.success(dailyService.quickSave(request))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "保存店铺日销失败")
        }
    }

    /** 日报表快捷编辑：按店铺平台路由到天猫 / 拼多多 / 自定义店铺日销 */
    @OperationLog(module = "电商数据", action = "日报表快捷修改店铺日销")
    @RequiresPermission(
        "ecommerce:daily-report:edit",
        "ecommerce:tmall-daily:edit",
        "ecommerce:pdd-daily:edit",
        "ecommerce:shop-daily:edit"
    )
    @PostMapping("/daily-report/quick-save")
    fun dailyReportQuickSave(
        @RequestBody request: EcommerceShopDailyQuickSaveRequest
    ): ResponseResult<Unit> {
        return try {
            dailyService.quickSaveRouted(request)
            ResponseResult.success(Unit)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "保存店铺日销失败")
        }
    }

    /** 导入模板：预置全部店铺代号 */
    @RequiresPermission("ecommerce:shop-daily:import")
    @GetMapping("/shop-daily/template")
    fun shopDailyTemplate(): ResponseEntity<*> {
        return try {
            val file = dailyImportService.buildTemplate()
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
            log.error("生成店铺日销导入模板失败", e)
            ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ResponseResult.error<Any>(e.message ?: "生成导入模板失败"))
        }
    }

    @OperationLog(module = "电商数据", action = "导入店铺日销数据")
    @RequiresPermission("ecommerce:shop-daily:import")
    @PostMapping("/shop-daily/import")
    fun shopDailyImport(@RequestParam("file") file: MultipartFile): ResponseResult<Long> {
        return try {
            if (file.isEmpty) return ResponseResult.error("请选择要导入的 Excel 文件")
            ResponseResult.success(
                asyncImportSubmitService.submit(
                    AsyncImportTypes.SHOP_DAILY, mapOf("file" to file), currentUsername()
                )
            )
        } catch (e: Exception) {
            log.error("店铺日销数据导入提交失败", e)
            ResponseResult.error(e.message ?: "店铺日销数据导入失败")
        }
    }

    /** 电商日报表 */
    @RequiresPermission("ecommerce:daily-report:view")
    @GetMapping("/daily-report")
    fun dailyReport(
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) date: LocalDate?
    ): ResponseResult<EcommerceDailyReportResponse> {
        return try {
            ResponseResult.success(dailyReportService.report(date ?: LocalDate.now()))
        } catch (e: Exception) {
            log.error("生成电商日报表失败", e)
            ResponseResult.error(e.message ?: "生成电商日报表失败")
        }
    }

    /** 店铺年度目标：按年返回全部店铺及目标 */
    @RequiresPermission("ecommerce:shop-year-target:view")
    @GetMapping("/shop-year-targets")
    fun yearTargetList(@RequestParam(required = false) year: Int?): ResponseResult<List<EcommerceShopTargetRow>> {
        return try {
            ResponseResult.success(yearTargetService.list(year ?: LocalDate.now().year))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询店铺年度目标失败")
        }
    }

    @OperationLog(module = "电商数据", action = "保存店铺年度目标")
    @RequiresPermission("ecommerce:shop-year-target:edit")
    @PostMapping("/shop-year-targets")
    fun yearTargetSave(@RequestBody request: EcommerceShopYearTargetSaveRequest): ResponseResult<Unit> {
        return try {
            yearTargetService.save(request)
            ResponseResult.success(Unit)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "保存店铺年度目标失败")
        }
    }

    /** 店铺年度目标导入模板：预置全部店铺代号与目标年份 */
    @RequiresPermission("ecommerce:shop-year-target:import")
    @GetMapping("/shop-year-targets/template")
    fun yearTargetTemplate(@RequestParam(required = false) year: Int?): ResponseEntity<*> {
        return try {
            val file = yearTargetService.buildTemplate(year)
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
            log.error("生成店铺年度目标导入模板失败", e)
            ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ResponseResult.error<Any>(e.message ?: "生成导入模板失败"))
        }
    }

    @OperationLog(module = "电商数据", action = "导入店铺年度目标")
    @RequiresPermission("ecommerce:shop-year-target:import")
    @PostMapping("/shop-year-targets/import")
    fun yearTargetImport(@RequestParam("file") file: MultipartFile): ResponseResult<Long> {
        return try {
            if (file.isEmpty) return ResponseResult.error("请选择要导入的 Excel 文件")
            ResponseResult.success(
                asyncImportSubmitService.submit(
                    AsyncImportTypes.SHOP_YEAR_TARGET, mapOf("file" to file), currentUsername()
                )
            )
        } catch (e: Exception) {
            log.error("店铺年度目标导入提交失败", e)
            ResponseResult.error(e.message ?: "店铺年度目标导入失败")
        }
    }

    /** 店铺月度目标导入模板：预置全部店铺代号与目标月份 */
    @RequiresPermission("ecommerce:shop-target:import")
    @GetMapping("/shop-targets/template")
    fun shopTargetTemplate(@RequestParam(required = false) month: String?): ResponseEntity<*> {
        return try {
            val file = targetService.buildTemplate(month)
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
            log.error("生成店铺月度目标导入模板失败", e)
            ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ResponseResult.error<Any>(e.message ?: "生成导入模板失败"))
        }
    }

    @OperationLog(module = "电商数据", action = "导入店铺月度目标")
    @RequiresPermission("ecommerce:shop-target:import")
    @PostMapping("/shop-targets/import")
    fun shopTargetImport(@RequestParam("file") file: MultipartFile): ResponseResult<Long> {
        return try {
            if (file.isEmpty) return ResponseResult.error("请选择要导入的 Excel 文件")
            ResponseResult.success(
                asyncImportSubmitService.submit(
                    AsyncImportTypes.SHOP_TARGET, mapOf("file" to file), currentUsername()
                )
            )
        } catch (e: Exception) {
            log.error("店铺月度目标导入提交失败", e)
            ResponseResult.error(e.message ?: "店铺月度目标导入失败")
        }
    }

    @RequiresPermission("ecommerce:shop-target:view")
    @GetMapping("/shop-targets")
    fun targetList(@RequestParam(required = false) month: String?): ResponseResult<List<EcommerceShopTargetRow>> {
        return try {
            val selected = month?.takeIf { it.isNotBlank() }
                ?: YearMonth.now().format(monthFmt)
            ResponseResult.success(targetService.list(selected))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询店铺月度目标失败")
        }
    }

    @OperationLog(module = "电商数据", action = "保存店铺月度目标")
    @RequiresPermission("ecommerce:shop-target:edit")
    @PostMapping("/shop-targets")
    fun targetSave(@RequestBody request: EcommerceShopTargetSaveRequest): ResponseResult<Unit> {
        return try {
            targetService.save(request)
            ResponseResult.success(Unit)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "保存店铺月度目标失败")
        }
    }

    @OperationLog(module = "电商数据", action = "日报表快捷修改店铺月度目标")
    @RequiresPermission("ecommerce:daily-report:edit", "ecommerce:shop-target:edit")
    @PostMapping("/shop-targets/quick-save")
    fun targetQuickSave(@RequestBody request: EcommerceShopTargetQuickSaveRequest): ResponseResult<Unit> {
        return try {
            targetService.quickSave(request)
            ResponseResult.success(Unit)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "保存店铺月度目标失败")
        }
    }

    private fun currentUsername(): String {
        val auth = SecurityContextHolder.getContext().authentication ?: return "system"
        return (auth.principal as? CustomUserDetails)?.username ?: "system"
    }
}
