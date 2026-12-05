package com.soofashion.mpts.module.mcp.dto

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

/** 罗盘首上架行：compass_msn_shelf 联 compass_msn_summary 取商品信息 */
data class McpShelfRow(
    var msn: String = "",
    var firstShelfTime: LocalDateTime? = null,
    var osn: String? = null,
    var productName: String? = null,
    var imageUrl: String? = null,
    var categoryName: String? = null
)

/** 货号在区间内的销售汇总（新品叠加与单款明细共用） */
data class McpMsnSalesRow(
    var msn: String = "",
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var activeDays: Int = 0
)

/** 品类按日汇总行 */
data class McpCategoryDailyRow(
    var statDate: LocalDate? = null,
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var exposureUv: Long = 0,
    var detailUv: Long = 0,
    var customerCount: Long = 0
)

/** 爱库存平台类目（aikucun_product） */
data class McpAikucunCategoryRow(
    var firstCategoryName: String? = null,
    var secondCategoryName: String? = null,
    var categoryName: String? = null,
    var productCount: Long = 0
)

/** 日期范围 */
data class McpDateRangeRow(
    var earliest: LocalDate? = null,
    var latest: LocalDate? = null,
    var total: Long = 0
)

/** 仓库 × 月份销售与拒退汇总行 */
data class McpMonthlyWarehouseRow(
    var month: String = "",
    var warehouse: String = "",
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var rejectQty: Long = 0,
    var rejectAmount: BigDecimal = BigDecimal.ZERO
)

/** 仓库 × 日期的销售与拒退汇总行（拒退分析一次扫描同时得出汇总/趋势/分仓） */
data class McpRejectDailyRow(
    var statDate: LocalDate? = null,
    var warehouse: String = "",
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var rejectQty: Long = 0,
    var rejectAmount: BigDecimal = BigDecimal.ZERO
)

/** 拒退 TOP 货号（只统计有拒退的行，按拒退金额排序） */
data class McpRejectMsnRow(
    var msn: String = "",
    var rejectQty: Long = 0,
    var rejectAmount: BigDecimal = BigDecimal.ZERO
)
