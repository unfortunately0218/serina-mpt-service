package com.soofashion.mpts.module.compass.controller

import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.compass.dto.CompassCategoryAnalysisResponse
import com.soofashion.mpts.module.compass.dto.CompassCategoryTrendResponse
import com.soofashion.mpts.module.compass.dto.CompassNewProductAnalysisResponse
import com.soofashion.mpts.module.compass.dto.CompassMsnCompareRequest
import com.soofashion.mpts.module.compass.dto.CompassMsnCompareResponse
import com.soofashion.mpts.module.compass.dto.CompassProductAnalysisPage
import com.soofashion.mpts.module.compass.dto.CompassProductDailyResponse
import com.soofashion.mpts.module.compass.dto.CompassRejectAnalysisResponse
import com.soofashion.mpts.module.compass.dto.CompassSalesOverviewResponse
import com.soofashion.mpts.module.compass.dto.CompassSupplierAnalysisResponse
import com.soofashion.mpts.module.compass.dto.CompassSupplierUnsetMsnRow
import com.soofashion.mpts.module.compass.dto.CompassWarehouseOnlineResponse
import com.soofashion.mpts.module.compass.dto.CompassWarehouseTimelineResponse
import com.soofashion.mpts.module.compass.service.CompassAnalysisService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/**
 * 罗盘数据分析（按菜单权限码鉴权）。
 * 未传日期区间时默认取最近 14 个有数据的日期。
 */
@RestController
@RequestMapping("/api/compass/analysis")
class CompassAnalysisController(
    private val service: CompassAnalysisService
) {

    private val dateFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    @RequiresPermission(
        "compass:analysis:overview:view",
        "compass:analysis:category:view",
        "compass:analysis:new-product:view",
        "compass:analysis:product:view",
        "compass:analysis:warehouse-online:view",
        "compass:analysis:warehouse-timeline:view",
        "compass:analysis:osn-compare:view",
        "compass:analysis:reject-return:view",
        "compass:analysis:activity-gantt:view",
        "compass:analysis:supplier:view"
    )
    @GetMapping("/warehouses")
    fun warehouses(): ResponseResult<List<String>> {
        return try {
            ResponseResult.success(service.availableWarehouses())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载仓库列表失败")
        }
    }

    @RequiresPermission("compass:analysis:overview:view")
    @GetMapping("/overview")
    fun overview(
        @RequestParam(required = false) days: Int?,
        @RequestParam(required = false) startDate: String?,
        @RequestParam(required = false) endDate: String?,
        @RequestParam(required = false) warehouses: String?,
        @RequestParam(required = false) compare: String?
    ): ResponseResult<CompassSalesOverviewResponse> {
        return try {
            ResponseResult.success(
                service.overview(
                    days, parseDate(startDate), parseDate(endDate),
                    parseWarehouses(warehouses), compare
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载销售数据总览失败")
        }
    }

    @RequiresPermission("compass:analysis:category:view")
    @GetMapping("/categories")
    fun categories(
        @RequestParam(required = false) days: Int?,
        @RequestParam(required = false) startDate: String?,
        @RequestParam(required = false) endDate: String?,
        @RequestParam(required = false) warehouses: String?,
        @RequestParam(required = false) compare: String?
    ): ResponseResult<CompassCategoryAnalysisResponse> {
        return try {
            ResponseResult.success(
                service.categories(
                    days, parseDate(startDate), parseDate(endDate),
                    parseWarehouses(warehouses), compare
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载三级品类分析失败")
        }
    }

    @RequiresPermission("compass:analysis:category:view")
    @GetMapping("/categories/trend")
    fun categoryTrend(
        @RequestParam(required = false) days: Int?,
        @RequestParam(required = false) startDate: String?,
        @RequestParam(required = false) endDate: String?,
        @RequestParam(required = false) warehouses: String?,
        @RequestParam categoryName: String
    ): ResponseResult<CompassCategoryTrendResponse> {
        return try {
            ResponseResult.success(
                service.categoryTrend(
                    days, parseDate(startDate), parseDate(endDate),
                    parseWarehouses(warehouses), categoryName
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载三级分类趋势失败")
        }
    }

    @RequiresPermission("compass:analysis:supplier:view")
    @GetMapping("/suppliers")
    fun suppliers(
        @RequestParam(required = false) days: Int?,
        @RequestParam(required = false) startDate: String?,
        @RequestParam(required = false) endDate: String?,
        @RequestParam(required = false) warehouses: String?,
        @RequestParam(required = false) compare: String?
    ): ResponseResult<CompassSupplierAnalysisResponse> {
        return try {
            ResponseResult.success(
                service.suppliers(
                    days, parseDate(startDate), parseDate(endDate),
                    parseWarehouses(warehouses), compare
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载供应商销售分析失败")
        }
    }

    @RequiresPermission("compass:analysis:supplier:view")
    @GetMapping("/suppliers/unset-msns")
    fun unsetSupplierMsns(
        @RequestParam(required = false) days: Int?,
        @RequestParam(required = false) startDate: String?,
        @RequestParam(required = false) endDate: String?,
        @RequestParam(required = false) warehouses: String?
    ): ResponseResult<List<CompassSupplierUnsetMsnRow>> {
        return try {
            ResponseResult.success(
                service.unsetSupplierMsns(
                    days, parseDate(startDate), parseDate(endDate),
                    parseWarehouses(warehouses)
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载未设置供应商明细失败")
        }
    }

    @RequiresPermission("compass:analysis:new-product:view")
    @GetMapping("/new-products")
    fun newProducts(
        @RequestParam(required = false) days: Int?,
        @RequestParam(required = false) startDate: String?,
        @RequestParam(required = false) endDate: String?,
        @RequestParam(required = false) warehouses: String?,
        @RequestParam(required = false) compare: String?,
        @RequestParam(required = false) mode: String?,
        @RequestParam(required = false) launchMonth: String?
    ): ResponseResult<CompassNewProductAnalysisResponse> {
        return try {
            ResponseResult.success(
                service.newProducts(
                    days, parseDate(startDate), parseDate(endDate),
                    parseWarehouses(warehouses), compare, mode, parseMonth(launchMonth)
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载新品动销率分析失败")
        }
    }

    @RequiresPermission("compass:analysis:warehouse-online:view")
    @GetMapping("/warehouse-online")
    fun warehouseOnline(
        @RequestParam(required = false) date: String?,
        @RequestParam(required = false) warehouses: String?
    ): ResponseResult<CompassWarehouseOnlineResponse> {
        return try {
            ResponseResult.success(
                service.warehouseOnline(parseDate(date), parseWarehouses(warehouses))
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载各仓在线货号分析失败")
        }
    }

    @RequiresPermission("compass:analysis:warehouse-timeline:view")
    @GetMapping("/warehouse-timeline")
    fun warehouseTimeline(
        @RequestParam(required = false) days: Int?,
        @RequestParam(required = false) startDate: String?,
        @RequestParam(required = false) endDate: String?,
        @RequestParam(required = false) warehouses: String?
    ): ResponseResult<CompassWarehouseTimelineResponse> {
        return try {
            ResponseResult.success(
                service.warehouseTimeline(
                    days, parseDate(startDate), parseDate(endDate), parseWarehouses(warehouses)
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载各仓销售对比时间轴失败")
        }
    }

    @RequiresPermission("compass:analysis:reject-return:view")
    @GetMapping("/reject-return")
    fun rejectReturn(
        @RequestParam(required = false) days: Int?,
        @RequestParam(required = false) startDate: String?,
        @RequestParam(required = false) endDate: String?,
        @RequestParam(required = false) warehouses: String?
    ): ResponseResult<CompassRejectAnalysisResponse> {
        return try {
            ResponseResult.success(
                service.rejectAnalysis(
                    days, parseDate(startDate), parseDate(endDate), parseWarehouses(warehouses)
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载拒退分析失败")
        }
    }

    @RequiresPermission("compass:analysis:product:view")
    @GetMapping("/products")
    fun products(
        @RequestParam(required = false) days: Int?,
        @RequestParam(required = false) startDate: String?,
        @RequestParam(required = false) endDate: String?,
        @RequestParam(required = false) warehouses: String?,
        @RequestParam(required = false) categories: String?,
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) msns: String?,
        @RequestParam(required = false) osns: String?,
        @RequestParam(required = false) granularity: String?,
        @RequestParam(required = false) sortBy: String?,
        @RequestParam(required = false) sortOrder: String?,
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long
    ): ResponseResult<CompassProductAnalysisPage> {
        return try {
            ResponseResult.success(
                service.products(
                    days, parseDate(startDate), parseDate(endDate),
                    parseWarehouses(warehouses), parseWarehouses(categories), keyword,
                    parseWarehouses(msns), parseWarehouses(osns),
                    granularity, sortBy, sortOrder, pageNum, pageSize
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载单品分析失败")
        }
    }

    /** 单品分析三级类目选项 */
    @RequiresPermission("compass:analysis:product:view")
    @GetMapping("/product-categories")
    fun productCategories(): ResponseResult<List<String>> {
        return try {
            ResponseResult.success(service.productCategories())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载三级类目列表失败")
        }
    }

    /** 单品销售详情：指定货号（优先）或款号的按日趋势与区间汇总 */
    @RequiresPermission("compass:analysis:product:view")
    @GetMapping("/product-daily")
    fun productDaily(
        @RequestParam(required = false) days: Int?,
        @RequestParam(required = false) startDate: String?,
        @RequestParam(required = false) endDate: String?,
        @RequestParam(required = false) warehouses: String?,
        @RequestParam(required = false) msn: String?,
        @RequestParam(required = false) osn: String?
    ): ResponseResult<CompassProductDailyResponse> {
        return try {
            ResponseResult.success(
                service.productDaily(
                    days, parseDate(startDate), parseDate(endDate),
                    msn, osn, parseWarehouses(warehouses)
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载单品销售详情失败")
        }
    }

    /**
     * 货号销售对比：固定三段口径（首次上架后14天 / 峰值销售14天 / 所选年份近14天）。
     */
    @RequiresPermission("compass:analysis:osn-compare:view")
    @PostMapping("/osn-compare")
    fun msnCompare(
        @RequestBody request: CompassMsnCompareRequest
    ): ResponseResult<CompassMsnCompareResponse> {
        return try {
            ResponseResult.success(
                service.msnCompare(request.msns, request.year, request.years, request.warehouses)
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载货号销售对比失败")
        }
    }

    private fun parseWarehouses(text: String?): List<String>? =
        text?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.takeIf { it.isNotEmpty() }

    private fun parseDate(text: String?): LocalDate? {
        if (text.isNullOrBlank()) return null
        val trimmed = text.trim().take(10)
        return runCatching { LocalDate.parse(trimmed, dateFmt) }.getOrElse {
            throw IllegalArgumentException("日期格式非法（需 yyyy-MM-dd）：$text")
        }
    }

    private fun parseMonth(text: String?): YearMonth? {
        if (text.isNullOrBlank()) return null
        val trimmed = text.trim().take(7)
        return runCatching { YearMonth.parse(trimmed) }.getOrElse {
            throw IllegalArgumentException("月份格式非法（需 yyyy-MM）：$text")
        }
    }

}

