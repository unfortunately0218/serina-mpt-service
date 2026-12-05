package com.soofashion.mpts.module.ecommerce.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 拼多多日销数据：数据日期为业务唯一键，保存各月 sheet 的全部维度。
 */
@TableName("pdd_daily_sales")
data class PddDailySalesEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 统计日期 */
    var statDate: LocalDate? = null,

    /** 净访客 */
    var netVisitors: Int? = null,

    /** 销售额 */
    var salesAmount: BigDecimal? = null,

    /** 成交订单数 */
    var orderCount: Int? = null,

    /** 成交买家数 */
    var buyerCount: Int? = null,

    /** 访客 */
    var visitors: Int? = null,

    /** 收藏数 */
    var favoriteCount: Int? = null,

    /** 收藏率 */
    var favoriteRate: BigDecimal? = null,

    /** UV */
    var uvValue: BigDecimal? = null,

    /** 补单金额 */
    var supplementAmount: BigDecimal? = null,

    /** 退款金额 */
    var refundAmount: BigDecimal? = null,

    /** 客单价 */
    var avgOrderValue: BigDecimal? = null,

    /** 总花费 */
    var totalCost: BigDecimal? = null,

    /** 总成交 */
    var totalDeal: BigDecimal? = null,

    /** 成交占比 */
    var dealRatio: BigDecimal? = null,

    /** 产出比 */
    var outputRatio: BigDecimal? = null,

    /** 支付转化率 */
    var payConversionRate: BigDecimal? = null,

    /** 成交转化率 */
    var dealConversionRate: BigDecimal? = null,

    /** 实收 */
    var netIncome: BigDecimal? = null,

    /** 退款率 */
    var refundRate: BigDecimal? = null,

    /** 退款单数 */
    var refundOrders: Int? = null,

    /** 粗算实发单数 */
    var roughShipOrders: Int? = null,

    /** 补单数量 */
    var supplementQty: Int? = null,

    /** 销售件数 */
    var salesQty: Int? = null,

    /** 转化率 */
    var conversionRate: BigDecimal? = null,

    var createdAt: LocalDateTime? = null,
    var updatedAt: LocalDateTime? = null
) : Serializable
