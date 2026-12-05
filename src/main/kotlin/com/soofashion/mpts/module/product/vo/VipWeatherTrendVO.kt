package com.soofashion.mpts.module.product.vo

import java.math.BigDecimal

/** 天气销售趋势：逐日天气 + 销售指标 */
data class VipWeatherTrendVO(
    val city: String,
    val startDate: String,
    val endDate: String,
    /** 天气接口是否可用；false 时 days 里的天气字段为空，销售指标照常返回 */
    val weatherAvailable: Boolean,
    val weatherMessage: String?,
    val days: List<VipWeatherTrendDay>,
    val summary: VipWeatherTrendSummary
)

data class VipWeatherTrendDay(
    val date: String,
    val weather: String?,
    val weatherCode: Int?,
    val tempMax: Double?,
    val tempMin: Double?,
    val rain: Double,
    val rained: Boolean,
    val salesAmount: BigDecimal,
    val salesQty: Long,
    val exposureUv: Long,
    val detailUv: Long,
    /** 0~1 的小数，前端按百分比展示 */
    val clickRate: BigDecimal,
    val conversionRate: BigDecimal
)

data class VipWeatherTrendSummary(
    val salesAmount: BigDecimal,
    val salesQty: Long,
    val exposureUv: Long,
    val detailUv: Long,
    val clickRate: BigDecimal,
    val conversionRate: BigDecimal,
    val rainyDays: Int,
    val avgTempMax: Double?,
    val totalRain: Double
)
