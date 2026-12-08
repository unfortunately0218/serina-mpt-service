package com.soofashion.mpts.module.product.vo

import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 商品销售分层结果（一个款可命中多个分层）
 */
data class ProductSalesTierVO(
    /** 销量分层：1-爆款 2-畅销款 3-平销款 4-动销款 5-滞销款 6-新品 0-未计算（未上架唯品会不参与） */
    val tier: Int = 0,

    /** 销量分层名称 */
    val tierName: String = "",

    /** 附加分层（可多个）：过季下架款 / 非应季爆款 / 应季款 */
    val tags: List<String> = emptyList(),

    /** 日销售（近 7 天销量 / 7） */
    val dailySales: BigDecimal = BigDecimal.ZERO,

    /** 近 7 天销量 */
    val salesQty7d: Long = 0,

    /** 近 30 天销量 */
    val salesQty30d: Long = 0,

    /** 计算时间 */
    val calcAt: LocalDateTime? = null
)

/**
 * 销售分层当前状态（列表工具栏展示上次计算时间）
 */
data class SalesTierStatusVO(
    /** 上次计算时间，从未计算过为 null */
    val lastCalcAt: LocalDateTime? = null,

    /** 已计算分层结果的款数 */
    val total: Int = 0
)

/**
 * 销售分层计算任务结果
 */
data class SalesTierCalcVO(
    /** 参与计算的款数 */
    val total: Int = 0,

    /** 各销量分层命中款数，key 为分层等级 1-6 */
    val tierCounts: Map<Int, Int> = emptyMap(),

    /** 各附加分层命中款数 */
    val tagCounts: Map<String, Int> = emptyMap(),

    /** 同时命中多个分层的款数 */
    val multiTierCount: Int = 0,

    /** 耗时（毫秒） */
    val elapsedMs: Long = 0,

    /** 计算时间 */
    val calcAt: LocalDateTime? = null
)
