package com.soofashion.mpts.module.order.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 数据库实体：biz_order_item 订单明细表（价格与商品信息快照）
 */
@TableName("biz_order_item")
data class BizOrderItemEntity(

    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 订单号 */
    var orderNo: String = "",

    /** SKU ID */
    var skuId: Long = 0,

    /** 商品ID(快照) */
    var productId: Long = 0,

    /** 款号(快照) */
    var osn: String? = null,

    /** 货号(快照) */
    var msn: String? = null,

    /** 条码(快照) */
    var barcode: String? = null,

    /** 颜色(快照) */
    var color: String = "",

    /** 尺码(快照) */
    var size: String = "",

    /** 商品名称(快照) */
    var productName: String? = null,

    /** 商品列表图URL(快照) */
    var productImage: String? = null,

    /** 成交单价(快照) */
    var unitPrice: BigDecimal = BigDecimal.ZERO,

    /** 数量 */
    var quantity: Int = 1,

    /** 小计(=unitPrice*quantity) */
    var subtotal: BigDecimal = BigDecimal.ZERO,

    @TableField("create_time")
    var createTime: LocalDateTime? = null
) : Serializable
