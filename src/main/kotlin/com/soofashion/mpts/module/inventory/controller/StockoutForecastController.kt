package com.soofashion.mpts.module.inventory.controller

import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.inventory.dto.StockoutBarcodeView
import com.soofashion.mpts.module.inventory.dto.StockoutDashboard
import com.soofashion.mpts.module.inventory.dto.StockoutForecastPage
import com.soofashion.mpts.module.inventory.dto.StockoutIgnoreRequest
import com.soofashion.mpts.module.inventory.dto.StockoutRemarkRequest
import com.soofashion.mpts.module.inventory.dto.StockoutReplenishRequest
import com.soofashion.mpts.module.inventory.dto.WarehouseOption
import com.soofashion.mpts.module.inventory.service.StockoutForecastService
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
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
    private val forecastService: StockoutForecastService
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
        @RequestParam(required = false) remark: String? = null
    ): ResponseResult<StockoutForecastPage> {
        return try {
            ResponseResult.success(
                forecastService.page(
                    pageNum, pageSize, windowDays,
                    keyword, osn, msn, category, status, sortBy, sortOrder, warehouse, remark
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
        @RequestParam(required = false) warehouse: String? = null
    ): ResponseEntity<*> {
        return try {
            val file = forecastService.export(windowDays, keyword, osn, msn, category, warehouse)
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
            ResponseResult.success(forecastService.setRemark(request.msn, request.remark))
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
        @RequestParam(required = false) warehouse: String? = null
    ): ResponseResult<StockoutBarcodeView> {
        return try {
            ResponseResult.success(forecastService.barcodes(msn, windowDays, warehouse))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询条码明细失败")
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
}
