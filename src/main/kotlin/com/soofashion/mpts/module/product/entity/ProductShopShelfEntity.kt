package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 前端商城上架 SKU（product_shop_shelf）
 *
 * 与唯品会 SKU 上架状态（product_sku.status）相互独立：
 * 每个 SKU 至多一条记录，无记录视为未上架。
 */
@TableName("product_shop_shelf")
data class ProductShopShelfEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 款号 */
    var osn: String = "",

    /** 货号 */
    var msn: String? = null,

    /** SKU ID（product_sku.id） */
    @TableField("sku_id")
    var skuId: Long = 0,

    /** 条码 */
    var barcode: String = "",

    /** 商城上架状态：1-上架，0-下架 */
    @TableField("shelf_status")
    var shelfStatus: Int = 0,

    @TableField("create_time")
    var createTime: LocalDateTime? = null,

    @TableField("update_time")
    var updateTime: LocalDateTime? = null
) : Serializable
