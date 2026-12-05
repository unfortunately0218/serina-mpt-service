package com.soofashion.mpts.module.product.dto

import java.math.BigDecimal

/**
 * 添加 SKU 请求（规格 = 颜色 + 尺码）
 */
data class SkuAddDTO(
    /** 款号 */
    var osn: String = "",
    /** 货号 */
    var msn: String? = null,
    /** 商品编码（MID，同一颜色共用） */
    var productCode: String? = null,
    /** SKU-ID（尺码ID） */
    var skuId: String? = null,
    /** 条码（全局唯一） */
    var barcode: String = "",
    /** 颜色 */
    var color: String = "",
    /** 尺码 */
    var size: String = "",
    /** 市场价 */
    var marketPrice: BigDecimal = BigDecimal.ZERO,
    /** 销售价 */
    var salePrice: BigDecimal = BigDecimal.ZERO,
    /** 含税成本（SKU 维度） */
    var costPrice: BigDecimal? = null,
    /** 唯品会底价（SKU 维度） */
    var floorPrice: BigDecimal? = null,
    /** 库存 */
    var stock: Int = 0,
    /** 是否可补货（按颜色同步） */
    var replenishable: Boolean = true
)

/**
 * 更新 SKU 请求（传 null 表示不修改）
 */
data class SkuUpdateDTO(
    var msn: String? = null,
    /** 商品编码（MID，同一颜色共用） */
    var productCode: String? = null,
    /** SKU-ID（尺码ID） */
    var skuId: String? = null,
    var barcode: String? = null,
    var color: String? = null,
    var size: String? = null,
    var marketPrice: BigDecimal? = null,
    var salePrice: BigDecimal? = null,
    var costPrice: BigDecimal? = null,
    var floorPrice: BigDecimal? = null,
    var stock: Int? = null,
    /** 是否可补货（按颜色同步） */
    var replenishable: Boolean? = null,
    var status: Int? = null
)

/**
 * 批量创建 SKU 请求：一次为一个商品创建多个颜色尺码组合
 */
data class SkuBatchAddDTO(
    /** 款号 */
    var osn: String = "",
    /** 货号（批量时所有 SKU 共用） */
    var msn: String? = null,
    /** SKU 列表 */
    var skus: List<SkuItemDTO> = emptyList()
) {
    data class SkuItemDTO(
        var barcode: String = "",
        var productCode: String? = null,
        var skuId: String? = null,
        var color: String = "",
        var size: String = "",
        var marketPrice: BigDecimal = BigDecimal.ZERO,
        var salePrice: BigDecimal = BigDecimal.ZERO,
        var costPrice: BigDecimal? = null,
        var floorPrice: BigDecimal? = null,
        var stock: Int = 0,
        var replenishable: Boolean = true
    )
}
