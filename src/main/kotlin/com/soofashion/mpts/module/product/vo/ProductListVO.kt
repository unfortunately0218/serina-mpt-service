package com.soofashion.mpts.module.product.vo

import com.soofashion.mpts.module.product.entity.ProductEntity
import java.io.Serializable
import java.math.BigDecimal

/**
 * 商品列表 VO：商品信息 + 列表图 + 款内货号 + 近 7/30 天销量
 */
data class ProductListVO(
    /** 商品信息 */
    val product: ProductEntity,

    /** 列表图 URL（列表图每商品 1 张，未配置时为 null） */
    val listImage: String? = null,

    /** 列表图缩略图 URL（云端为官方图片处理地址，本地为后端压缩接口） */
    val listThumb: String? = null,

    /** 列表图ID，用于缩略图缓存失效 */
    val listImageId: Long? = null,

    /** 整个款的 SKU 聚合状态：0-全部下架，1-全部上架，2-部分上架；无 SKU 时回退商品状态 */
    val skuStatus: Int = 0,

    /** 是否可补：款级可补且全部 SKU 颜色可补才算可补（与筛选口径一致） */
    val replenishable: Boolean = true,

    /** 款内全部货号及 SKU 上架状态（来自 SKU，按货号升序） */
    val msnStatuses: List<MsnStatusVO> = emptyList(),

    /** 上架货号的商品ID（MID），用于跳转唯品会详情；优先全部上架，其次部分上架 */
    val shelfProductCode: String? = null,

    /** 前端商城上架状态：0-全部下架，1-全部上架，2-部分上架（来自 product_shop_shelf） */
    val shopStatus: Int = 0,

    /** 是否已上传到爱库存（按 osn 批量实时比对，不落库） */
    val aikucunUploaded: Boolean = false,

    /** 近 7/30 天销量（按平台拆分） */
    val sales: ProductSalesVO = ProductSalesVO(),

    /** 销售分层（销量分层 + 季节/状态附加分层；未计算时为 null） */
    val salesTier: ProductSalesTierVO? = null,

    /** 独占标签（一个款至多一个） */
    val exclusive: ProductLockTagVO? = null,

    /** 保留标签（一个款可多个，不同用户各一个） */
    val reserved: List<ProductLockTagVO> = emptyList(),

    /** 清仓计划名称（已推进计划中审批允许清仓的款才有） */
    val clearancePlanName: String? = null,

    /** 款内各货号的含税成本 / 唯品会底价（货号维度，前端聚合展示；无权限时清空） */
    var msnPrices: List<ProductMsnPriceVO> = emptyList(),

    /** 款内全部 SKU 的价格明细（市场价/销售价/含税成本/唯品会底价，SKU 维度） */
    var skuPrices: List<ProductSkuPriceVO> = emptyList(),

    /** 整款可用库存：云仓 + 箱及仓位（主仓、进货仓），按 SKU 条码汇总 */
    var availableStock: Int = 0,

    /** 是否线下款：货号前缀命中「主仓（线下款）」分仓规则 */
    var offlineStyle: Boolean = false
) : Serializable

/**
 * SKU 维度价格明细
 */
data class ProductSkuPriceVO(
    val id: Long? = null,
    val msn: String? = null,
    val color: String = "",
    val size: String = "",
    val barcode: String = "",
    val marketPrice: BigDecimal = BigDecimal.ZERO,
    val salePrice: BigDecimal = BigDecimal.ZERO,
    /** 含税成本，无权限时为 null */
    val costPrice: BigDecimal? = null,
    /** 唯品会底价，无权限时为 null */
    val floorPrice: BigDecimal? = null,
    /** 可用库存：云仓 + 箱及仓位（主仓、进货仓） */
    val stock: Int = 0,
    /** 云仓可售库存 */
    val cloudStock: Int = 0,
    /** 箱及仓位-主仓净库存 */
    val boxMainStock: Int = 0,
    /** 箱及仓位-进货仓净库存 */
    val boxPurchaseStock: Int = 0,
    /** 箱及仓位-天猫仓净库存 */
    val boxTmallStock: Int = 0
) : Serializable

/**
 * 款内货号及对应 SKU 的上架状态汇总
 */
data class MsnStatusVO(
    /** 货号 */
    val msn: String = "",

    /** SKU 状态汇总：0-全部下架，1-全部上架，2-部分上架 */
    val status: Int = 0,

    /** 该货号的商品ID（MID） */
    val productCode: String? = null
) : Serializable

/**
 * 商品近 7/30 天销量汇总
 */
data class ProductSalesVO(
    val quantity7d: Long = 0,

    val quantity30d: Long = 0,

    /** 各平台明细，仅包含有销量的平台 */
    val platforms: List<PlatformSalesVO> = emptyList()
) : Serializable

/**
 * 单平台（或平台下单个店铺）近 7/30 天销量
 */
data class PlatformSalesVO(
    /** 平台名称（唯品会 / 爱库存 / 聚水潭订单的平台站点，如淘宝天猫、拼多多） */
    val platform: String = "",

    /** 聚水潭店铺名称；唯品会、爱库存不区分店铺，为空 */
    val shopName: String = "",

    val quantity7d: Long = 0,

    val quantity30d: Long = 0
) : Serializable
