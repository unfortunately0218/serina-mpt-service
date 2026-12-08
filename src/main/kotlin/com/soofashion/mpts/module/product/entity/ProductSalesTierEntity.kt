package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 商品销售分层计算结果（product_sales_tier）
 *
 * 一个款（osn）可同时命中多个分层：tier 为销量分层（1-6，互斥单选），
 * tags 为季节/状态附加分层（可多个，JSON 数组字符串）。
 */
@TableName("product_sales_tier")
data class ProductSalesTierEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 款号 */
    var osn: String = "",

    /** 销量分层：1-爆款 2-畅销款 3-平销款 4-动销款 5-滞销款 6-新品 0-未计算 */
    var tier: Int = 0,

    /** 附加分层（JSON 数组），如 ["过季下架款","应季款"] */
    var tags: String = "[]",

    /** 近 7 天销量 */
    @TableField("sales_qty_7d")
    var salesQty7d: Long = 0,

    /** 近 30 天销量 */
    @TableField("sales_qty_30d")
    var salesQty30d: Long = 0,

    /** 日销售 = 近 7 天销量 / 7 */
    @TableField("daily_sales")
    var dailySales: BigDecimal = BigDecimal.ZERO,

    /** 款号推导季节，如 2026冬 */
    var season: String = "",

    /** 计算时间 */
    @TableField("calc_at")
    var calcAt: LocalDateTime? = null
) : Serializable
