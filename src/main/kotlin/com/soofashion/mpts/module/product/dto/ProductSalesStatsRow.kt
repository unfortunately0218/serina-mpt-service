package com.soofashion.mpts.module.product.dto

/**
 * 商品近 7/30 天销量聚合行（code = 款号 osn）
 *
 * platform 为空表示该口径不区分平台（唯品会/爱库存）；聚水潭口径按平台站点 + 店铺拆分。
 */
data class ProductSalesStatsRow(
    val code: String = "",
    val platform: String = "",
    /** 聚水潭店铺名称；唯品会/爱库存口径为空 */
    val shopName: String = "",
    val quantity7d: Long = 0,
    val quantity30d: Long = 0
)
