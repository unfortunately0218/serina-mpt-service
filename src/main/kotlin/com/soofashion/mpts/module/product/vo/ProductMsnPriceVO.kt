package com.soofashion.mpts.module.product.vo

import java.io.Serializable
import java.math.BigDecimal

/**
 * 商品列表用：款内单个货号的含税成本与唯品会底价
 *
 * 商品列表按款（osn）一行展示，款下各货号价格可能不同，
 * 因此按货号明细下发，由前端聚合展示（相同则单值，不同则区间 + 明细气泡）。
 */
data class ProductMsnPriceVO(
    /** 货号（款号 + 色号） */
    val msn: String = "",

    /** 色号 / 颜色 */
    val color: String = "",

    /** 含税成本 */
    val costPrice: BigDecimal? = null,

    /** 唯品会底价，可为空 */
    val floorPrice: BigDecimal? = null
) : Serializable
