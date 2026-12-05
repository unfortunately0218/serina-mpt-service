package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 数据库实体：product_sku 表（SKU）
 *
 * 规格 = 颜色（color）+ 尺码（size）：同款（osn）下"颜色+尺码"组合唯一对应一个 SKU，条码全局唯一。
 */
@TableName("product_sku")
data class ProductSkuEntity(

    /** SKU ID */
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 款号 */
    var osn: String = "",

    /** 货号 */
    var msn: String? = null,

    /** 商品ID（MID，货号级） */
    @TableField("product_code")
    var productCode: String? = null,

    /** SKU-ID（尺码ID） */
    @TableField("sku_id")
    var skuId: String? = null,

    /** 条码（全局唯一） */
    var barcode: String = "",

    /** 颜色（规格维度1） */
    var color: String = "",

    /** 尺码（规格维度2） */
    var size: String = "",

    /** 市场价 */
    var marketPrice: BigDecimal = BigDecimal.ZERO,

    /** 销售价 */
    var salePrice: BigDecimal = BigDecimal.ZERO,

    /** 含税成本（SKU 维度） */
    @TableField("cost_price")
    var costPrice: BigDecimal? = null,

    /** 唯品会底价（SKU 维度） */
    @TableField("floor_price")
    var floorPrice: BigDecimal? = null,

    /** 库存 */
    var stock: Int = 0,

    /** 锁定库存(已下单未发货)；可售 = stock - lockedStock */
    var lockedStock: Int = 0,

    /** 是否可补货（按颜色同步，true-可补 false-不可补） */
    var replenishable: Boolean = true,

    /** 状态(1-启用，0-停用) */
    var status: Int = 1,

    /** 创建时间 */
    @TableField("create_time")
    var createTime: LocalDateTime? = null,

    /** 更新时间 */
    @TableField("update_time")
    var updateTime: LocalDateTime? = null,

    /** 创建人 */
    var creator: String? = null
) : Serializable
