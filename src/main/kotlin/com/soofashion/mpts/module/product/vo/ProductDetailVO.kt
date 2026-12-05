package com.soofashion.mpts.module.product.vo

import com.soofashion.mpts.module.product.entity.ProductEntity
import com.soofashion.mpts.module.product.entity.ProductImageEntity
import com.soofashion.mpts.module.product.entity.ProductSkuEntity
import java.io.Serializable

/**
 * 商品详情 VO：商品信息 + 全部图片（按类型分组）+ SKU 列表 + 规格维度
 */
data class ProductDetailVO(
    /** 商品信息 */
    val product: ProductEntity,

    /** 全部图片（按 position 升序，含 imageType，前端可按类型分组） */
    val images: List<ProductImageEntity> = emptyList(),

    /** 图片按类型分组：类型 -> 图片列表 */
    val imagesByType: Map<String, List<ProductImageEntity>> = emptyMap(),

    /** SKU 列表（按颜色、尺码排序） */
    val skus: List<ProductSkuEntity> = emptyList(),

    /** 可选颜色（SKU 颜色去重，按出现顺序） */
    val colors: List<String> = emptyList(),

    /** 可选尺码（SKU 尺码去重，按出现顺序） */
    val sizes: List<String> = emptyList()
) : Serializable
