package com.soofashion.mpts.module.product.controller

import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.mq.AsyncImportSubmitService
import com.soofashion.mpts.common.mq.AsyncImportTypes
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.product.service.VipPriceLevels
import com.soofashion.mpts.module.product.service.VipPricePlanService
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
import java.math.BigDecimal
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * 唯品会价格体系（平台对标价 + 五档价格维护）
 *
 * 两个导入入口：
 * - 平台对标价导入：选价格等级，整批写该等级的对标价；
 * - 价格体系导入：货号 + 各等级价格，支持模板下载。
 */
@RestController
@RequestMapping("/api/vip-price-plan")
class VipPricePlanController(
    private val planService: VipPricePlanService,
    private val submitService: AsyncImportSubmitService
) {

    /** 价格体系分页列表（支持款号 / 货号批量、三级品类）；货号可能上千个，改 POST 走 body */
    @RequiresPermission("product:price-plan:view")
    @PostMapping("/list")
    fun list(@RequestBody request: VipPricePlanListRequest): ResponseResult<Map<String, Any?>> {
        return try {
            ResponseResult.success(
                planService.page(
                    request.pageNum, request.pageSize, request.osns, request.msns,
                    request.category, request.warnOnly, request.online,
                    request.salesAmountMin, request.salesAmountMax,
                    request.styleSalesAmountMin, request.styleSalesAmountMax,
                    request.remark, request.sortBy, request.sortOrder,
                    request.priceLevel, request.priceMin, request.priceMax,
                    request.warningCodes, request.notJoinLevels,
                    showCostPrice = canCostView(),
                    showFloorPrice = canFloorView()
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询价格体系失败")
        }
    }

    /** 三级品类下拉选项 */
    @RequiresPermission("product:price-plan:view")
    @GetMapping("/categories")
    fun categories(): ResponseResult<List<String>> {
        return try {
            ResponseResult.success(planService.categories())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询三级品类失败")
        }
    }

    /** 下载价格体系导入模板 */
    @RequiresPermission("product:price-plan:import-price")
    @GetMapping("/template")
    fun template(): ResponseEntity<*> {
        return try {
            val file = planService.buildImportTemplate()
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
                .body(ResponseResult.error<Any>(e.message ?: "生成导入模板失败"))
        }
    }

    /** 导出报名表：专享价 / 优享降 / 快抢价（只导出价格体系里已有该等级价格的货号） */
    @RequiresPermission("product:price-plan:export")
    @GetMapping("/export")
    fun export(
        @RequestParam type: String,
        @RequestParam(defaultValue = "3") level: Int,
        @RequestParam(required = false) subLevel: Int? = null,
        @RequestParam(required = false) osns: List<String>? = null,
        @RequestParam(required = false) msns: List<String>? = null,
        @RequestParam(required = false) category: List<String>? = null,
        @RequestParam(defaultValue = "false") warnOnly: Boolean = false,
        @RequestParam(required = false) online: Int? = null,
        @RequestParam(required = false) salesAmountMin: BigDecimal? = null,
        @RequestParam(required = false) salesAmountMax: BigDecimal? = null,
        @RequestParam(required = false) styleSalesAmountMin: BigDecimal? = null,
        @RequestParam(required = false) styleSalesAmountMax: BigDecimal? = null,
        @RequestParam(required = false) remark: String? = null
    ): ResponseEntity<*> {
        return try {
            if (level !in VipPriceLevels.DAILY..VipPriceLevels.SPECIAL) {
                return badRequest("价格等级不合法")
            }
            if (type.equals(VipPricePlanService.REPORT_ENJOY, true)) {
                val sub = subLevel ?: VipPriceLevels.PLATINUM
                if (sub >= level) {
                    return badRequest("优享降的价格等级必须高于专享价价格等级")
                }
            }
            val file = planService.exportReport(
                type, level, subLevel, osns, msns, category, warnOnly, online,
                salesAmountMin, salesAmountMax, styleSalesAmountMin, styleSalesAmountMax, remark
            )
            xlsxResponse(file)
        } catch (e: Exception) {
            ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ResponseResult.error<Any>(e.message ?: "导出报名表失败"))
        }
    }

    /** 导出款式价格体系（当前筛选范围，勾选/全部通用） */
    @RequiresPermission("product:price-plan:export")
    @GetMapping("/export/prices")
    fun exportPrices(
        @RequestParam(required = false) osns: List<String>? = null,
        @RequestParam(required = false) msns: List<String>? = null,
        @RequestParam(required = false) category: List<String>? = null,
        @RequestParam(defaultValue = "false") warnOnly: Boolean = false,
        @RequestParam(required = false) online: Int? = null,
        @RequestParam(required = false) salesAmountMin: BigDecimal? = null,
        @RequestParam(required = false) salesAmountMax: BigDecimal? = null,
        @RequestParam(required = false) styleSalesAmountMin: BigDecimal? = null,
        @RequestParam(required = false) styleSalesAmountMax: BigDecimal? = null,
        @RequestParam(required = false) remark: String? = null,
        @RequestParam(required = false) sortBy: String? = null,
        @RequestParam(required = false) sortOrder: String? = null,
        @RequestParam(required = false) priceLevel: Int? = null,
        @RequestParam(required = false) priceMin: BigDecimal? = null,
        @RequestParam(required = false) priceMax: BigDecimal? = null,
        @RequestParam(required = false) warningCodes: List<String>? = null
    ): ResponseEntity<*> {
        return try {
            val file = planService.exportPrices(
                osns, msns, category, warnOnly, online,
                salesAmountMin, salesAmountMax, styleSalesAmountMin, styleSalesAmountMax,
                remark, sortBy, sortOrder,
                priceLevel, priceMin, priceMax, warningCodes,
                showCostPrice = canCostView(),
                showFloorPrice = canFloorView()
            )
            xlsxResponse(file)
        } catch (e: Exception) {
            ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ResponseResult.error<Any>(e.message ?: "导出价格体系失败"))
        }
    }

    private fun xlsxResponse(file: com.soofashion.mpts.module.product.dto.ProductPriceTemplateFile): ResponseEntity<*> {
        val encoded = URLEncoder.encode(file.fileName, StandardCharsets.UTF_8).replace("+", "%20")
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''$encoded")
            .contentType(
                MediaType.parseMediaType(
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                )
            )
            .body(file.content)
    }

    private fun badRequest(message: String): ResponseEntity<*> =
        ResponseEntity.status(HttpStatus.BAD_REQUEST)
            .contentType(MediaType.APPLICATION_JSON)
            .body(ResponseResult.error<Any>(message))

    /** 提交价格体系导入任务（货号 + 各等级价格） */
    @OperationLog(module = "商品管理", action = "导入唯品会价格体系")
    @RequiresPermission("product:price-plan:import-price")
    @PostMapping("/prices/import")
    fun importPrices(@RequestParam("file") file: MultipartFile): ResponseResult<Long> {
        return try {
            if (file.isEmpty) return ResponseResult.error("请选择要导入的文件")
            val name = file.originalFilename.orEmpty().lowercase()
            if (!name.endsWith(".xlsx") && !name.endsWith(".xls")) {
                return ResponseResult.error("仅支持 .xlsx / .xls 文件")
            }
            ResponseResult.success(
                submitService.submit(
                    AsyncImportTypes.VIP_PRICE_PLAN,
                    mapOf("file" to file),
                    currentUsername()
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "提交价格体系导入任务失败")
        }
    }

    /** 提交平台对标价导入任务（level 为该文件对应的价格等级） */
    @OperationLog(module = "商品管理", action = "导入唯品会对标价")
    @RequiresPermission("product:price-plan:import-benchmark")
    @PostMapping("/benchmark/import")
    fun importBenchmark(
        @RequestParam("file") file: MultipartFile,
        @RequestParam("level") level: Int
    ): ResponseResult<Long> {
        return try {
            if (file.isEmpty) return ResponseResult.error("请选择要导入的文件")
            if (level !in VipPriceLevels.DAILY..VipPriceLevels.SPECIAL) {
                return ResponseResult.error("请选择该文件对应的价格等级")
            }
            if (level == VipPriceLevels.DAILY) {
                return ResponseResult.error("日常活动没有平台对标价，请选择活动等级")
            }
            val name = file.originalFilename.orEmpty().lowercase()
            if (!name.endsWith(".xlsx") && !name.endsWith(".xls")) {
                return ResponseResult.error("仅支持 .xlsx / .xls 文件")
            }
            ResponseResult.success(
                submitService.submit(
                    AsyncImportTypes.VIP_PRICE_BENCHMARK,
                    mapOf("file" to file),
                    currentUsername(),
                    mapOf("level" to level)
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "提交对标价导入任务失败")
        }
    }

    /** 弹窗保存五档价格（任一档为空表示不参加该等级活动，保存后高档自动收敛） */
    @OperationLog(module = "商品管理", action = "调整唯品会价格体系")
    @RequiresPermission("product:price-plan:edit")
    @PutMapping("/{msn}/prices")
    fun updatePrices(
        @PathVariable msn: String,
        @RequestBody request: PriceBatchRequest
    ): ResponseResult<Any> {
        return try {
            val prices = linkedMapOf(
                VipPriceLevels.DAILY to request.daily,
                VipPriceLevels.GOLD to request.gold,
                VipPriceLevels.PLATINUM to request.platinum,
                VipPriceLevels.SUPER_PLATINUM to request.superPlatinum,
                VipPriceLevels.SPECIAL to request.special
            )
            ResponseResult.success(
                planService.updatePrices(
                    msn,
                    prices,
                    request.targetMsns.orEmpty().filter { it.isNotBlank() && it != msn },
                    currentUsername()
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "保存价格失败")
        }
    }

    /** 保存备注（只改备注，不动价格） */
    @OperationLog(module = "商品管理", action = "编辑唯品会价格体系备注")
    @RequiresPermission("product:price-plan:edit")
    @PutMapping("/{msn}/remark")
    fun updateRemark(
        @PathVariable msn: String,
        @RequestBody request: RemarkRequest
    ): ResponseResult<String> {
        return try {
            ResponseResult.success(planService.updateRemark(msn, request.remark.orEmpty(), currentUsername()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "保存备注失败")
        }
    }

    /** 备注自动完成候选（关键字模糊匹配，前端随输入实时刷新） */
    @RequiresPermission("product:price-plan:view")
    @GetMapping("/remarks")
    fun remarks(@RequestParam(required = false) keyword: String? = null): ResponseResult<List<String>> {
        return try {
            ResponseResult.success(planService.remarkOptions(keyword))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询备注失败")
        }
    }

    /** 同款其他颜色（编辑弹窗里勾选一起保存） */
    @RequiresPermission("product:price-plan:view")
    @GetMapping("/style/{osn}/msns")
    fun styleMsns(@PathVariable osn: String): ResponseResult<List<Map<String, String>>> {
        return try {
            ResponseResult.success(planService.styleMsns(osn))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询同款颜色失败")
        }
    }

    /** 删除一条警示（确认处理完后不再提示，下次编辑/导入重算） */
    @OperationLog(module = "商品管理", action = "删除唯品会价格体系警示")
    @RequiresPermission("product:price-plan:edit")
    @DeleteMapping("/warnings/{id}")
    fun deleteWarning(@PathVariable id: Long): ResponseResult<Any> {
        return try {
            planService.deleteWarning(id)
            ResponseResult.success(null)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "删除警示失败")
        }
    }

    /** 批量删除警示（勾选多行时一次清掉，需要编辑权限） */
    @OperationLog(module = "商品管理", action = "批量删除唯品会价格体系警示")
    @RequiresPermission("product:price-plan:edit")
    @PostMapping("/warnings/batch-delete")
    fun deleteWarnings(@RequestBody request: WarningIdsRequest): ResponseResult<Int> {
        return try {
            ResponseResult.success(planService.deleteWarnings(request.ids.orEmpty()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "批量删除警示失败")
        }
    }

    data class WarningIdsRequest(val ids: List<Long>? = null)

    /**
     * 一键重建警示：勾选行（scope=selected + msns）或当前筛选结果（scope=filtered + 筛选条件）
     *
     * 警示平时在编辑/导入时落库，历史数据不会自动回溯；这里按当前口径重算一次。
     */
    @OperationLog(module = "商品管理", action = "重建唯品会价格体系警示")
    @RequiresPermission("product:price-plan:edit")
    @PostMapping("/warnings/recalc")
    fun recalcWarnings(@RequestBody request: WarningRecalcRequest): ResponseResult<Int> {
        return try {
            val count = if (request.scope == "selected") {
                planService.recalcWarningsByMsns(request.msns.orEmpty(), currentUsername())
            } else {
                planService.recalcWarningsByFilter(
                    request.osns, request.msns, request.category, request.warnOnly ?: false,
                    request.online, request.salesAmountMin, request.salesAmountMax,
                    request.styleSalesAmountMin, request.styleSalesAmountMax, request.remark,
                    request.priceLevel, request.priceMin, request.priceMax, request.warningCodes,
                    currentUsername()
                )
            }
            ResponseResult.success(count)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "重建警示失败")
        }
    }

    data class VipPricePlanListRequest(
        val pageNum: Long = 1,
        val pageSize: Long = 20,
        /** 款号 / 货号批量筛选，数量可能很大，走 POST body */
        val osns: List<String>? = null,
        val msns: List<String>? = null,
        val category: List<String>? = null,
        val warnOnly: Boolean = false,
        /** 款式在线状态：1=只看在线、0=只看不在线 */
        val online: Int? = null,
        val salesAmountMin: BigDecimal? = null,
        val salesAmountMax: BigDecimal? = null,
        val styleSalesAmountMin: BigDecimal? = null,
        val styleSalesAmountMax: BigDecimal? = null,
        val remark: String? = null,
        val sortBy: String? = null,
        val sortOrder: String? = null,
        /** 活动价格筛选：价格等级（1..5，不传=任一档）+ 价格区间 */
        val priceLevel: Int? = null,
        val priceMin: BigDecimal? = null,
        val priceMax: BigDecimal? = null,
        /** 警示类型筛选（可多选，命中任意一个即保留） */
        val warningCodes: List<String>? = null,
        /** 不参与活动等级（可多选，命中任一未参与的等级即保留） */
        val notJoinLevels: List<Int>? = null
    )

    data class WarningRecalcRequest(
        /** selected=勾选行，其它=按当前筛选条件 */
        val scope: String? = null,
        val msns: List<String>? = null,
        val osns: List<String>? = null,
        val category: List<String>? = null,
        val warnOnly: Boolean? = false,
        val online: Int? = null,
        val salesAmountMin: BigDecimal? = null,
        val salesAmountMax: BigDecimal? = null,
        val styleSalesAmountMin: BigDecimal? = null,
        val styleSalesAmountMax: BigDecimal? = null,
        val remark: String? = null,
        val priceLevel: Int? = null,
        val priceMin: BigDecimal? = null,
        val priceMax: BigDecimal? = null,
        val warningCodes: List<String>? = null
    )

    data class PriceBatchRequest(
        val daily: BigDecimal? = null,
        val gold: BigDecimal? = null,
        val platinum: BigDecimal? = null,
        val superPlatinum: BigDecimal? = null,
        val special: BigDecimal? = null,
        /** 同款其他货号：勾选后一起保存同样的价格 */
        val targetMsns: List<String>? = null
    )

    data class RemarkRequest(val remark: String? = null)

    data class PriceUpdateRequest(
        val level: Int = 1,
        val price: BigDecimal? = null
    )

    private fun currentUsername(): String {
        val auth = SecurityContextHolder.getContext().authentication ?: return "system"
        return (auth.principal as? CustomUserDetails)?.username ?: "system"
    }

    /** 是否具备某个权限（含成本/底价敏感字段的是否下发） */
    private fun can(permissionCode: String): Boolean {
        val auth = SecurityContextHolder.getContext().authentication ?: return false
        if (auth.authorities.any { it.authority == "ROLE_ADMIN" }) return true
        return auth.authorities.any { it.authority == permissionCode }
    }

    /** 查看成本 */
    private fun canCostView(): Boolean = can("product:list:cost-view")

    /** 查看底价 */
    private fun canFloorView(): Boolean = can("product:list:floor-view")
}
