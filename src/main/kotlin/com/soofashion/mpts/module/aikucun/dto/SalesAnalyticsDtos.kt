package com.soofashion.mpts.module.aikucun.dto

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

/** 销售总览 */
data class AikucunSalesOverviewVO(
    val startDate: LocalDate,
    val endDate: LocalDate,
    val orderCount: Long = 0,
    val buyerCount: Long = 0,
    val productCount: Long = 0,
    val quantity: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    /** 取消前销量（含已取消订单/商品行） */
    val grossQuantity: Long = 0,
    /** 取消前销售额（含已取消订单/商品行） */
    val grossSalesAmount: BigDecimal = BigDecimal.ZERO,
    val refundAmount: BigDecimal = BigDecimal.ZERO,
    val avgOrderAmount: BigDecimal = BigDecimal.ZERO,
    val avgItemPrice: BigDecimal = BigDecimal.ZERO,
    val trend: List<AikucunSalesTrendPoint> = emptyList(),
    val statusDistribution: List<AikucunSalesStatusPoint> = emptyList(),
    val topCategories: List<AikucunSalesDimensionItem> = emptyList(),
    val topProvinces: List<AikucunSalesRegionItem> = emptyList()
)

data class AikucunSalesTrendPoint(
    val statDate: LocalDate,
    val orderCount: Long = 0,
    val quantity: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO
)

data class AikucunSalesStatusPoint(
    val status: Int,
    val orderCount: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO
)

/** 档期活动分析 */
data class AikucunSalesActivityResponse(
    val startDate: LocalDate,
    val endDate: LocalDate,
    val totalSalesAmount: BigDecimal = BigDecimal.ZERO,
    val activitySalesAmount: BigDecimal = BigDecimal.ZERO,
    val activityOrderCount: Long = 0,
    val activityCount: Long = 0,
    val rows: List<AikucunSalesActivityItem> = emptyList()
)

data class AikucunSalesActivityItem(
    val activityId: String,
    val activityName: String? = null,
    /** 档期区间按所选区间内首末订单时间推导 */
    val firstOrderTime: LocalDateTime? = null,
    val lastOrderTime: LocalDateTime? = null,
    val orderCount: Long = 0,
    val buyerCount: Long = 0,
    val productCount: Long = 0,
    val quantity: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val refundAmount: BigDecimal = BigDecimal.ZERO,
    val avgOrderAmount: BigDecimal = BigDecimal.ZERO,
    /** 占所选区间总销售额比例（%） */
    val share: BigDecimal = BigDecimal.ZERO
)

/** 品类/品牌分析 */
data class AikucunSalesDimensionResponse(
    val startDate: LocalDate,
    val endDate: LocalDate,
    val dimension: String,
    val totalSalesAmount: BigDecimal = BigDecimal.ZERO,
    val totalQuantity: Long = 0,
    val totalOrderCount: Long = 0,
    val rows: List<AikucunSalesDimensionItem> = emptyList()
)

data class AikucunSalesDimensionItem(
    val name: String,
    val fullName: String? = null,
    val orderCount: Long = 0,
    val quantity: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val refundAmount: BigDecimal = BigDecimal.ZERO,
    val share: BigDecimal = BigDecimal.ZERO,
    val avgPrice: BigDecimal = BigDecimal.ZERO
)

/** 地域分析 */
data class AikucunSalesRegionResponse(
    val startDate: LocalDate,
    val endDate: LocalDate,
    val dimension: String,
    val totalSalesAmount: BigDecimal = BigDecimal.ZERO,
    val totalQuantity: Long = 0,
    val totalOrderCount: Long = 0,
    val rows: List<AikucunSalesRegionItem> = emptyList()
)

data class AikucunSalesRegionItem(
    val province: String,
    val city: String? = null,
    val name: String,
    val orderCount: Long = 0,
    val quantity: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val refundAmount: BigDecimal = BigDecimal.ZERO,
    val share: BigDecimal = BigDecimal.ZERO
)

/** 单品分析（分页） */
data class AikucunSalesProductPage(
    val startDate: LocalDate,
    val endDate: LocalDate,
    val pageNum: Long,
    val pageSize: Long,
    val total: Long,
    val rows: List<AikucunSalesProductItem> = emptyList()
)

data class AikucunSalesProductItem(
    val spuKey: String,
    val goodsName: String? = null,
    val itemCode: String? = null,
    val merStyleNo: String? = null,
    val barcode: String? = null,
    val brandName: String? = null,
    val category: String? = null,
    val categoryPath: String? = null,
    val goodsImage: String? = null,
    val orderCount: Long = 0,
    val quantity: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val refundAmount: BigDecimal = BigDecimal.ZERO,
    val avgPrice: BigDecimal = BigDecimal.ZERO
)

/** 单品分析类目筛选选项（区间内有销售的类目路径；productCount 为区间内有销售的单品数） */
data class AikucunSalesCategoryOption(
    val name: String,
    val path: String,
    val productCount: Long = 0
)

data class AikucunSalesCategoryOptionRow(
    var name: String = "",
    var path: String = "",
    var productCount: Long = 0
)

// ---------- Mapper 行 ----------

data class AikucunSalesTotalsRow(
    var orderCount: Long = 0,
    var buyerCount: Long = 0,
    var productCount: Long = 0,
    var quantity: Long = 0,
    var grossQuantity: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var grossSalesAmount: BigDecimal = BigDecimal.ZERO,
    var refundAmount: BigDecimal = BigDecimal.ZERO
)

data class AikucunSalesTrendRow(
    var statDate: LocalDate? = null,
    var orderCount: Long = 0,
    var quantity: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO
)

data class AikucunSalesStatusRow(
    var status: Int? = null,
    var orderCount: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO
)

data class AikucunSalesDimensionRow(
    var dimensionName: String = "",
    var fullName: String? = null,
    var orderCount: Long = 0,
    var quantity: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var refundAmount: BigDecimal = BigDecimal.ZERO
)

data class AikucunSalesRegionRow(
    var province: String = "",
    var city: String = "",
    var orderCount: Long = 0,
    var quantity: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var refundAmount: BigDecimal = BigDecimal.ZERO
)

data class AikucunSalesActivityRow(
    var activityId: String = "",
    var activityName: String? = null,
    var firstOrderTime: LocalDateTime? = null,
    var lastOrderTime: LocalDateTime? = null,
    var orderCount: Long = 0,
    var buyerCount: Long = 0,
    var productCount: Long = 0,
    var quantity: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var refundAmount: BigDecimal = BigDecimal.ZERO
)

data class AikucunSalesProductRow(
    var spuKey: String? = null,
    var goodsName: String? = null,
    var itemCode: String? = null,
    var merStyleNo: String? = null,
    var barcode: String? = null,
    var brandName: String? = null,
    var category: String? = null,
    var categoryPath: String? = null,
    var goodsImage: String? = null,
    var orderCount: Long = 0,
    var quantity: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var refundAmount: BigDecimal = BigDecimal.ZERO
)
