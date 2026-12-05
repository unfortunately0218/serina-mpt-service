package com.soofashion.mpts.module.ecommerce.dto

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

/** 站外销售按日期汇总 */
data class VipExternalDailyRow(
    var statDate: LocalDate? = null,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var salesQty: Long = 0,
    var customerCount: Long = 0,
    var activeMsns: Int = 0,
    var netSalesAmount: BigDecimal = BigDecimal.ZERO,
    var returnQty: Long = 0,
    var rejectQty: Long = 0,
    var rejectAmount: BigDecimal = BigDecimal.ZERO
)

/** 站外拒退按货号汇总（供罗盘拒退分析合并） */
data class VipExternalRejectMsnRow(
    var msn: String = "",
    var productName: String? = null,
    var categoryName: String? = null,
    var productLink: String? = null,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var salesQty: Long = 0,
    var rejectQty: Long = 0,
    var rejectAmount: BigDecimal = BigDecimal.ZERO
)

/** 站外销售按渠道汇总 */
data class VipExternalChannelRow(
    var channelName: String = "",
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var salesQty: Long = 0,
    var customerCount: Long = 0,
    var activeMsns: Int = 0
)

/** 站外销售按渠道 + 日期汇总 */
data class VipExternalChannelDailyRow(
    var channelName: String = "",
    var statDate: LocalDate? = null,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var salesQty: Long = 0
)

/** 站外销售按货号汇总 */
data class VipExternalMsnRow(    var msn: String = "",
    var productName: String? = null,
    var categoryName: String? = null,
    var productLink: String? = null,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var salesQty: Long = 0,
    var customerCount: Long = 0
)

/** 站外销售按品类汇总 */
data class VipExternalCategoryRow(
    var categoryName: String = "",
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var salesQty: Long = 0,
    var activeMsns: Int = 0
)

/** 站外销售总览 */
data class VipExternalOverview(
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val importedAt: LocalDateTime? = null,
    val totalAmount: BigDecimal = BigDecimal.ZERO,
    val totalQty: Long = 0,
    val totalCustomers: Long = 0,
    val channels: List<VipExternalChannelRow> = emptyList(),
    val daily: List<VipExternalDailyRow> = emptyList(),
    val topMsns: List<VipExternalMsnRow> = emptyList(),
    val categories: List<VipExternalCategoryRow> = emptyList()
)

/** 站外销售明细行（第三方货号粒度，按天保留） */
data class VipExternalSalesDetailRow(
    val id: Long = 0,
    val statDate: LocalDate,
    val channelName: String,
    val productId: String,
    val msn: String,
    val productName: String? = null,
    val categoryName: String? = null,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val salesQty: Long = 0,
    val customerCount: Long = 0,
    val netSalesAmount: BigDecimal = BigDecimal.ZERO,
    val netSalesQty: Long = 0,
    val returnQty: Long = 0,
    val rejectQty: Long = 0,
    val rejectReturnQty: Long = 0,
    val returnAmount: BigDecimal = BigDecimal.ZERO,
    val rejectAmount: BigDecimal = BigDecimal.ZERO,
    val rejectReturnAmount: BigDecimal = BigDecimal.ZERO,
    val returnRate: BigDecimal? = null,
    val rejectRate: BigDecimal? = null,
    val rejectReturnRate: BigDecimal? = null,
    val productLink: String? = null,
    val importedAt: LocalDateTime? = null
)
