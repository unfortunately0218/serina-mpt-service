package com.soofashion.mpts.module.product.dto

import java.math.BigDecimal

/**
 * 创建商品请求
 */
data class ProductCreateDTO(
    /** 商品编码（业务唯一；前端不再维护，缺省时按 SPUID / 款号兜底） */
    var productCode: String = "",
    /** SPU-ID（款级） */
    var spuId: String? = null,
    /** 商品名称 */
    var name: String = "",
    /** 款号（唯一） */
    var osn: String = "",
    /** 三级品类 */
    var category: String = "",
    /** 品牌SN（名称由品牌档案带出） */
    var brandSn: String = "",
    /** 供应商 */
    var supplier: String = "",
    /** 供应商编码 */
    var supplierCode: String = "",
    /** 市场价 */
    var marketPrice: BigDecimal = BigDecimal.ZERO,
    /** 销售价 */
    var salePrice: BigDecimal = BigDecimal.ZERO,
    /** 商品状态(1-上架，0-下架) */
    var status: Int = 1,
    /** 季节 */
    var seasons: String = "",
    /** 商品标签 */
    var tags: List<String> = emptyList(),
    /** 是否可补货（款维度） */
    var replenishable: Boolean = true,
    /** 货期天数（款维度） */
    var leadTimeDays: Int = 10,
    /** 补货起订量（款维度，默认 1） */
    var replenishMoq: Int = 0
)

/**
 * 更新商品请求（传 null 表示不修改）
 */
data class ProductUpdateDTO(
    var productCode: String? = null,
    var spuId: String? = null,
    var name: String? = null,
    var osn: String? = null,
    var category: String? = null,
    var brandSn: String? = null,
    var supplier: String? = null,
    var supplierCode: String? = null,
    var marketPrice: BigDecimal? = null,
    var salePrice: BigDecimal? = null,
    var status: Int? = null,
    var seasons: String? = null,
    var tags: List<String>? = null,
    var replenishable: Boolean? = null,
    var leadTimeDays: Int? = null,
    var replenishMoq: Int? = null
)

/** 批量修改款维度的补货属性 */
data class ProductBatchPatchDTO(
    val ids: List<Long> = emptyList(),
    /** null 表示不修改 */
    val replenishable: Boolean? = null,
    /** null 表示不修改 */
    val leadTimeDays: Int? = null,
    /** null 表示不修改 */
    val replenishMoq: Int? = null
)
