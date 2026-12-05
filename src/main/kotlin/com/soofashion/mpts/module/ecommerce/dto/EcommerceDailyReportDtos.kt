package com.soofashion.mpts.module.ecommerce.dto

import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 电商日报表：自营 / 合作分组，逐店铺展示日销、月销、目标完成率与同比。
 */
data class EcommerceDailyReportResponse(
    val reportDate: LocalDate,
    /** 当周上一天（报表日期 - 7 天） */
    val lastWeekDate: LocalDate,
    /** 去年同日（报表日期 - 1 年） */
    val lastYearDate: LocalDate,
    /** 当月结束日期 */
    val monthEnd: LocalDate,
    /** 月时间进度（%） */
    val monthProgress: BigDecimal,
    /** 年时间进度（%） */
    val yearProgress: BigDecimal,
    val groups: List<EcommerceDailyReportGroup> = emptyList(),
    val total: EcommerceDailyReportTotal
) : Serializable

data class EcommerceDailyReportGroup(
    /** self=自营，partner=合作 */
    val key: String,
    val name: String,
    val daySales: BigDecimal,
    val monthSales: BigDecimal,
    val shops: List<EcommerceDailyReportShop> = emptyList()
) : Serializable

data class EcommerceDailyReportShop(
    val shopKey: String,
    /** 平台代码：vip / tmall / pdd / aikucun / douyin 等 */
    val platform: String,
    val shopName: String,
    val shopCode: String,
    /** 是否允许在日报表中双击编辑日销：唯品会由平台数据管理，不可编辑 */
    val editable: Boolean = false,
    /** 当日销售额 */
    val daySales: BigDecimal,
    /** 本月累计销售额 */
    val monthSales: BigDecimal,
    /** 本年累计销售额 */
    val yearSales: BigDecimal,
    /** 当月销售额目标 */
    val monthTarget: BigDecimal? = null,
    /** 月度完成率（%） */
    val monthRate: BigDecimal? = null,
    /** 年度目标（按月目标合计） */
    val yearTarget: BigDecimal? = null,
    /** 年度目标完成率（%） */
    val yearRate: BigDecimal? = null,
    /** 上周同日销售额 */
    val lastWeekSales: BigDecimal,
    val lastWeekRate: BigDecimal? = null,
    /** 去年同日销售额 */
    val lastYearSales: BigDecimal,
    val lastYearRate: BigDecimal? = null
) : Serializable

data class EcommerceDailyReportTotal(
    val daySales: BigDecimal,
    val monthSales: BigDecimal,
    val yearSales: BigDecimal,
    val monthTarget: BigDecimal? = null,
    val monthRate: BigDecimal? = null,
    val yearTarget: BigDecimal? = null,
    val yearRate: BigDecimal? = null,
    val lastWeekSales: BigDecimal,
    val lastWeekRate: BigDecimal? = null,
    val lastYearSales: BigDecimal,
    val lastYearRate: BigDecimal? = null
) : Serializable

/** 唯品会按仓库组逐日汇总 */
data class VipGroupDailyRow(
    val statDate: LocalDate? = null,
    val groupName: String = "",
    val salesAmount: BigDecimal = BigDecimal.ZERO
)
