package com.soofashion.mpts.module.product.dto

/**
 * 货号对应的平台标识：MID（商品ID）、SPUID（款/SPU 标识）与商品链接，来源 compass_sku_sales
 */
data class VipMsnIdRow(
    val msn: String = "",
    val mid: String? = null,
    val spu: String? = null,
    val productUrl: String? = null
)
