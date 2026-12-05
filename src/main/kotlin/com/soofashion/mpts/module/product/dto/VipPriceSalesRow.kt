package com.soofashion.mpts.module.product.dto

import java.math.BigDecimal

/**
 * 价格体系用的近 7 天货号销售聚合行（来源：compass_sku_sales，货号粒度）
 */
data class VipPriceSalesRow(
    val msn: String = "",
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO
)
