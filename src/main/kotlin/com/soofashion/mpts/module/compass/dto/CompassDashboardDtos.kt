package com.soofashion.mpts.module.compass.dto

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

/** 分仓前缀规则：按最长前缀优先命中，归入 groupName */
data class WarehousePrefixRule(
    val prefix: String = "",
    val groupName: String = ""
)

/** 罗盘看板：按统计日期 + 仓库组聚合的原始行 */
data class CompassDashboardDailyRow(
    var statDate: LocalDate? = null,
    var warehouseName: String = "",
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var exposureUv: Long = 0,
    var detailUv: Long = 0,
    var favoriteCount: Long = 0,
    var cartUv: Long = 0,
    var activeStyles: Int = 0,
    var activeMsns: Int = 0,
    var latestImportedAt: LocalDateTime? = null
)

data class CompassDashboardTrendPoint(
    val statDate: LocalDate,
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val exposureUv: Long = 0,
    val detailUv: Long = 0
)

/** 主仓分析原始行：品类或价格段聚合结果 */
data class CompassDashboardBreakdownRow(
    var name: String = "",
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO
)

/** 主仓分析项：含件单价与销量/销售额占比 */
data class CompassDashboardBreakdownItem(
    val name: String = "",
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val avgPrice: BigDecimal = BigDecimal.ZERO,
    val salesQtyShare: BigDecimal = BigDecimal.ZERO,
    val salesAmountShare: BigDecimal = BigDecimal.ZERO
)

data class CompassDashboardWarehouse(
    val name: String = "",
    /** 该组包含的仓库名（主仓可能合并「主仓」「主仓（线下款）」） */
    val warehouseNames: List<String> = emptyList(),
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val exposureUv: Long = 0,
    val detailUv: Long = 0,
    val favoriteCount: Long = 0,
    val cartUv: Long = 0,
    /** 有动销的款数 */
    val activeStyles: Int = 0,
    /** 有动销的货号数 */
    val activeMsns: Int = 0,
    /** 商详UV / 曝光UV，百分比 */
    val clickRate: BigDecimal = BigDecimal.ZERO,
    /** 销售额环比，百分比；上期无数据时为 null */
    val salesAmountChange: BigDecimal? = null,
    /** 销量环比，百分比；上期无数据时为 null */
    val salesQtyChange: BigDecimal? = null,
    /** 最新日期销售额占全仓比例，百分比 */
    val salesAmountShare: BigDecimal = BigDecimal.ZERO,
    val trend: List<CompassDashboardTrendPoint> = emptyList()
)

data class CompassDashboardOverview(
    /** 最新统计日期 */
    val statDate: LocalDate? = null,
    /** 上一统计日期（用于环比） */
    val prevDate: LocalDate? = null,
    /** 罗盘数据最近导入时间 */
    val importedAt: LocalDateTime? = null,
    /** 趋势天数 */
    val days: Int = 14,
    val main: CompassDashboardWarehouse? = null,
    val branches: List<CompassDashboardWarehouse> = emptyList(),
    val total: CompassDashboardWarehouse? = null,
    /** 主仓最新日品类分析（按销售额降序，超出部分合并为「其他」） */
    val mainCategories: List<CompassDashboardBreakdownItem> = emptyList(),
    /** 主仓最新日价格段分析（按件单价升序） */
    val mainPriceBands: List<CompassDashboardBreakdownItem> = emptyList()
)
