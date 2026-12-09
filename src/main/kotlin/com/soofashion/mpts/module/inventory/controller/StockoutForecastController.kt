package com.soofashion.mpts.module.inventory.controller

import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.inventory.dto.StockoutBarcodeView
import com.soofashion.mpts.module.inventory.dto.StockoutDashboard
import com.soofashion.mpts.module.inventory.dto.StockoutForecastPage
import com.soofashion.mpts.module.inventory.dto.StockoutIgnoreRequest
import com.soofashion.mpts.module.inventory.dto.StockoutMsnRow
import com.soofashion.mpts.module.inventory.dto.StockoutRemarkRequest
import com.soofashion.mpts.module.inventory.dto.StockoutReplenishRequest
import com.soofashion.mpts.module.inventory.dto.InTransitRow
import com.soofashion.mpts.module.inventory.dto.InTransitSaveRequest
import com.soofashion.mpts.module.inventory.dto.WarehouseOption
import com.soofashion.mpts.module.inventory.service.StockoutForecastService
import com.soofashion.mpts.module.product.service.ProductService
import com.soofashion.mpts.module.wps.dto.InTransitArrivalOption
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * 断货预估：结合聚水潭有效订单、主仓/进货仓库存、云仓库存（需要 inventory:stockout-forecast 权限）。
 */
@RestController
@RequestMapping("/api/inventory/stockout-forecast")
class StockoutForecastController(
    private val forecastService: StockoutForecastService,
    private val productService: ProductService
) {

    @RequiresPermission("inventory:stockout-forecast:view")
    @GetMapping
    fun page(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(defaultValue = "7") windowDays: Int,
        @RequestParam(required = false) keyword: String? = null,
        @RequestParam(required = false) osn: List<String>? = null,
        @RequestParam(required = false) msn: List<String>? = null,
        @RequestParam(required = false) category: String? = null,
        @RequestParam(required = false) status: String? = null,
        @RequestParam(required = false) sortBy: String? = null,
        @RequestParam(required = false) sortOrder: String? = null,
        @RequestParam(required = false) warehouse: String? = null,
        @RequestParam(required = false) remark: String? = null,
        @RequestParam(required = false) supplier: List<String>? = null,
        @RequestParam(required = false) supplierCode: List<String>? = null,
        @RequestParam(required = false) salesTier: List<String>? = null,
        @RequestParam(required = false) clearance: Boolean? = null,
        @RequestParam(required = false) tags: List<String>? = null,
        @RequestParam(required = false) arrival: List<String>? = null
    ): ResponseResult<StockoutForecastPage> {
        return try {
            ResponseResult.success(
                forecastService.page(
                    pageNum, pageSize, windowDays,
                    keyword, osn, msn, category, status, sortBy, sortOrder, warehouse, remark,
                    supplier, supplierCode, salesTier, clearance, tags, arrival
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询断货预估失败")
        }
    }

    /** 导出明细 xlsx：只含已断货 / 即将断货，可售正常与已忽略（未考核）款式不参与导出 */
    @RequiresPermission("inventory:stockout-forecast:view")
    @GetMapping("/export")
    fun export(
        @RequestParam(defaultValue = "7") windowDays: Int,
        @RequestParam(required = false) keyword: String? = null,
        @RequestParam(required = false) osn: List<String>? = null,
        @RequestParam(required = false) msn: List<String>? = null,
        @RequestParam(required = false) category: String? = null,
        @RequestParam(required = false) warehouse: String? = null,
        @RequestParam(required = false) remark: String? = null,
        @RequestParam(required = false) supplier: List<String>? = null,
        @RequestParam(required = false) supplierCode: List<String>? = null,
        @RequestParam(required = false) salesTier: List<String>? = null,
        @RequestParam(required = false) clearance: Boolean? = null,
        @RequestParam(required = false) tags: List<String>? = null,
        @RequestParam(required = false) arrival: List<String>? = null
    ): ResponseEntity<*> {
        return try {
            val file = forecastService.export(
                windowDays, keyword, osn, msn, category, warehouse, remark,
                supplier, supplierCode, salesTier, clearance, tags, arrival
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
                .body(ResponseResult.error<Any>(e.message ?: "导出断货预估明细失败"))
        }
    }

    @RequiresPermission("inventory:stockout-forecast:view")
    @PostMapping("/ignore")
    fun ignore(@RequestBody request: StockoutIgnoreRequest): ResponseResult<Int> {
        return try {
            ResponseResult.success(forecastService.setIgnored(request.osns, request.ignored))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "更新忽略款式失败")
        }
    }

    @RequiresPermission("inventory:stockout-forecast:view")
    @PostMapping("/remark")
    fun remark(@RequestBody request: StockoutRemarkRequest): ResponseResult<Int> {
        return try {
            ResponseResult.success(
                forecastService.setRemark(request.msn, request.remark, request.expireAt)
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "保存货号备注失败")
        }
    }

    @RequiresPermission("inventory:stockout-forecast:view")
    @PostMapping("/replenish")
    fun replenish(@RequestBody request: StockoutReplenishRequest): ResponseResult<Int> {
        return try {
            ResponseResult.success(
                forecastService.updateReplenish(
                    request.osn, request.leadTimeDays, request.replenishable
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "修改补货属性失败")
        }
    }

    /** 供应商 / 商品标签筛选选项：与商品列表同源，断货预估页无需商品列表权限 */
    @RequiresPermission("inventory:stockout-forecast:view")
    @GetMapping("/filters")
    fun filters(): ResponseResult<Map<String, Any>> {
        return try {
            ResponseResult.success(
                mapOf(
                    "suppliers" to productService.listSuppliers(),
                    "tags" to productService.listTags()
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询筛选选项失败")
        }
    }

    @RequiresPermission("inventory:stockout-forecast:view")
    @GetMapping("/warehouses")
    fun warehouses(): ResponseResult<List<WarehouseOption>> {
        return try {
            ResponseResult.success(forecastService.warehouseOptions())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询分仓失败")
        }
    }

    @RequiresPermission("inventory:stockout-forecast:view")
    @GetMapping("/barcodes")
    fun barcodes(
        @RequestParam("msn") msn: String,
        @RequestParam(defaultValue = "7") windowDays: Int,
        @RequestParam(required = false) warehouse: String? = null,
        @RequestParam(required = false) arrival: List<String>? = null
    ): ResponseResult<StockoutBarcodeView> {
        return try {
            ResponseResult.success(forecastService.barcodes(msn, windowDays, warehouse, arrival))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询条码明细失败")
        }
    }

    /** 回货时间筛选项：来自金山文档导入的补货在途 */
    @RequiresPermission("inventory:stockout-forecast:view")
    @GetMapping("/in-transit/arrivals")
    fun inTransitArrivals(): ResponseResult<List<InTransitArrivalOption>> {
        return try {
            ResponseResult.success(forecastService.inTransitArrivals())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询回货时间失败")
        }
    }

    /** 补货在途明细（人工维护列表）：读取沿用查看权限 */
    @RequiresPermission("inventory:stockout-forecast:view")
    @GetMapping("/in-transit")
    fun inTransitRows(
        @RequestParam(required = false) keyword: String? = null,
        @RequestParam(required = false) arrival: List<String>? = null,
        @RequestParam(required = false) msn: String? = null
    ): ResponseResult<List<InTransitRow>> {
        return try {
            ResponseResult.success(forecastService.inTransitRows(keyword, arrival, msn))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询补货在途明细失败")
        }
    }

    /** 人工维护补货在途：qty<=0 删除该条码当日记录；与金山导入共用写权限 */
    @RequiresPermission("inventory:stockout-forecast:wps-import")
    @PostMapping("/in-transit")
    fun saveInTransitRow(@RequestBody request: InTransitSaveRequest): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(forecastService.saveInTransitRow(request, currentUsername()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "保存在途数量失败")
        }
    }

    private fun currentUsername(): String {
        val auth = SecurityContextHolder.getContext().authentication ?: return "system"
        val principal = auth.principal
        return if (principal is org.springframework.security.core.userdetails.UserDetails) {
            principal.username
        } else {
            principal?.toString() ?: "system"
        }
    }

    @RequiresPermission("inventory:stockout-forecast:view")
    @GetMapping("/dashboard")
    fun dashboard(): ResponseResult<StockoutDashboard> {
        return try {
            ResponseResult.success(forecastService.dashboard())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询库存看板失败")
        }
    }

    /** 库存看板「未设置供应商」货号明细 */
    @RequiresPermission("inventory:stockout-forecast:view")
    @GetMapping("/dashboard/unset-suppliers")
    fun dashboardUnsetSuppliers(): ResponseResult<List<StockoutMsnRow>> {
        return try {
            ResponseResult.success(forecastService.dashboardUnsetSupplierRows())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询未设置供应商明细失败")
        }
    }
}
