package com.soofashion.mpts.module.ecommerce.dto

import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 平台销售对比时间轴：单日指标。
 * 平台不支持的口径保持 0，前端按平台展示「-」。
 */
data class PlatformTimelinePoint(
    val statDate: LocalDate? = null,
    val exposureUv: Long = 0,
    val detailUv: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val salesQty: Long = 0,
    val customerCount: Long = 0,
    /** 购买转化率（%）：唯品会=客户数/商详UV，天猫=支付买家数/访客数，拼多多=成交买家数/访客 */
    val conversionRate: BigDecimal = BigDecimal.ZERO
) : Serializable

/** 单条时间轴序列：平台 + 店铺（唯品会为 main / all 维度） */
data class PlatformTimelineSeries(
    val key: String = "",
    /** vip / tmall / pdd / aikucun */
    val platform: String = "",
    /** 天猫店铺名；唯品会 main/all；单店铺平台为空 */
    val shop: String = "",
    val current: List<PlatformTimelinePoint> = emptyList(),
    val lastYear: List<PlatformTimelinePoint> = emptyList()
) : Serializable

/** 店铺筛选项，key 与序列 key 一致 */
data class PlatformTimelineOption(
    val key: String = "",
    val platform: String = "",
    val shop: String = ""
) : Serializable

data class PlatformTimelineResponse(
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val lastYearStartDate: LocalDate? = null,
    val lastYearEndDate: LocalDate? = null,
    /** 各平台最早业务日期，前端据此判断是否还能继续向前加载 */
    val earliestDate: LocalDate? = null,
    val days: Int = 0,
    /** 本期日期轴 */
    val dates: List<LocalDate> = emptyList(),
    val options: List<PlatformTimelineOption> = emptyList(),
    val series: List<PlatformTimelineSeries> = emptyList()
) : Serializable

/** 查询行：各平台日汇总统一映射（不支持的列返回 0） */
data class PlatformDailyRow(
    val statDate: LocalDate? = null,
    val shop: String = "",
    val exposureUv: Long = 0,
    val detailUv: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val salesQty: Long = 0,
    val customerCount: Long = 0
)

/** 唯品会仓库前缀规则（按前缀匹配仓库维度） */
data class PlatformWarehouseRule(
    val prefix: String = "",
    val groupName: String = ""
)

/** 各平台数据日期范围 */
data class PlatformDateRange(
    val earliest: LocalDate? = null,
    val latest: LocalDate? = null
)
