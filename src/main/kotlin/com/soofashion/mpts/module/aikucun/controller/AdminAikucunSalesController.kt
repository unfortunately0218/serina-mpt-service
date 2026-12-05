package com.soofashion.mpts.module.aikucun.controller

import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesActivityResponse
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesCategoryOption
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesDimensionResponse
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesOverviewVO
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesProductPage
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesRegionResponse
import com.soofashion.mpts.module.aikucun.service.AikucunSalesAnalyticsService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * 爱库存销售分析 /api/admin/aikucun/sales（需要 aikucun-sales:* 权限）。
 * 日期参数 YYYY-MM-DD，未传时默认最近 30 天。
 */
@RestController
@RequestMapping("/api/admin/aikucun/sales")
class AdminAikucunSalesController(
    private val service: AikucunSalesAnalyticsService
) {

    @RequiresPermission("aikucun-sales:overview:view")
    @GetMapping("/overview")
    fun overview(
        @RequestParam(required = false) startDate: String?,
        @RequestParam(required = false) endDate: String?
    ): ResponseResult<AikucunSalesOverviewVO> {
        return try {
            ResponseResult.success(service.overview(parseDate(startDate), parseDate(endDate)))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载销售总览失败")
        }
    }

    @RequiresPermission("aikucun-sales:overview:view")
    @GetMapping("/activities")
    fun activities(
        @RequestParam(required = false) startDate: String?,
        @RequestParam(required = false) endDate: String?
    ): ResponseResult<AikucunSalesActivityResponse> {
        return try {
            ResponseResult.success(service.activities(parseDate(startDate), parseDate(endDate)))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载档期活动分析失败")
        }
    }

    @RequiresPermission("aikucun-sales:category:view")
    @GetMapping("/categories")
    fun categories(
        @RequestParam(required = false) startDate: String?,
        @RequestParam(required = false) endDate: String?,
        @RequestParam(required = false) dimension: String?
    ): ResponseResult<AikucunSalesDimensionResponse> {
        return try {
            ResponseResult.success(
                service.categories(parseDate(startDate), parseDate(endDate), dimension)
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载品类分析失败")
        }
    }

    @RequiresPermission("aikucun-sales:region:view")
    @GetMapping("/regions")
    fun regions(
        @RequestParam(required = false) startDate: String?,
        @RequestParam(required = false) endDate: String?,
        @RequestParam(required = false) dimension: String?
    ): ResponseResult<AikucunSalesRegionResponse> {
        return try {
            ResponseResult.success(
                service.regions(parseDate(startDate), parseDate(endDate), dimension)
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载地域分析失败")
        }
    }

    @RequiresPermission("aikucun-sales:product:view")
    @GetMapping("/products")
    fun products(
        @RequestParam(required = false) startDate: String?,
        @RequestParam(required = false) endDate: String?,
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) categories: List<String>?,
        @RequestParam(required = false) styleNos: List<String>?,
        @RequestParam(required = false) itemCodes: List<String>?,
        @RequestParam(required = false) sortBy: String?
    ): ResponseResult<AikucunSalesProductPage> {
        return try {
            ResponseResult.success(
                service.products(
                    parseDate(startDate),
                    parseDate(endDate),
                    pageNum,
                    pageSize,
                    keyword,
                    categories,
                    styleNos,
                    itemCodes,
                    sortBy
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载单品分析失败")
        }
    }

    /** 单品分析的类目筛选选项（区间内有销售的三级类目完整路径） */
    @RequiresPermission("aikucun-sales:product:view")
    @GetMapping("/product-categories")
    fun productCategories(
        @RequestParam(required = false) startDate: String?,
        @RequestParam(required = false) endDate: String?
    ): ResponseResult<List<AikucunSalesCategoryOption>> {
        return try {
            ResponseResult.success(
                service.productCategories(parseDate(startDate), parseDate(endDate))
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载类目选项失败")
        }
    }

    private fun parseDate(text: String?): LocalDate? {
        if (text.isNullOrBlank()) return null
        return try {
            LocalDate.parse(text.trim())
        } catch (e: DateTimeParseException) {
            null
        }
    }

}
