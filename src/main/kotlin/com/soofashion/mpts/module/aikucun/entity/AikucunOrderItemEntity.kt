package com.soofashion.mpts.module.aikucun.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 爱库存订单商品明细 aikucun_order_item
 *
 * 平台一个 SKU 一行，物流与优惠信息以 JSON 原样保存，详情页按需解析展示。
 */
@TableName("aikucun_order_item")
data class AikucunOrderItemEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    var orderNo: String = "",

    /** 平台 SKU 订单号 */
    var skuOrderNo: String = "",

    /** 1 待发货 / 2 已发货 / 6 用户取消 / 7 系统取消 / 21 部分发货；6 也用于售后退款，需结合 cancelReason 区分 */
    var skuOrderStatus: Int? = null,

    /** 取消/退款原因：售后退款、订单取消…（含“退”的为售后退款，不算取消） */
    var cancelReason: String? = null,

    var goodsName: String? = null,

    var barcode: String? = null,

    var skuId: String? = null,

    var merchantSkuCode: String? = null,

    var modelNo: String? = null,

    var merStyleNo: String? = null,

    var styleNo: String? = null,

    var itemCode: String? = null,

    var goodsSpec: String? = null,

    var brandId: String? = null,

    var brandName: String? = null,

    var settlementPrice: BigDecimal? = null,

    var settlementPriceAftProm: BigDecimal? = null,

    var sendPrice: BigDecimal? = null,

    @TableField("sale_price_2b")
    var salePrice2b: BigDecimal? = null,

    var realPayAmount: BigDecimal? = null,

    var refundAmount: BigDecimal? = null,

    var skuNum: Int = 0,

    var sentNum: Int = 0,

    var needSendNum: Int = 0,

    var cancelNum: Int = 0,

    var onAfterSaleNum: Int = 0,

    var isFreeGift: Int? = null,

    /** 商品首图 */
    var goodsImage: String? = null,

    /** 商品标签，逗号分隔 */
    var productTags: String? = null,

    /** goodsLogisticsInfos 原始 JSON */
    var logisticsJson: String? = null,

    /** discountDetails 原始 JSON */
    var discountJson: String? = null,

    @TableField("create_time")
    var createTime: LocalDateTime? = null,

    @TableField("update_time")
    var updateTime: LocalDateTime? = null
) : Serializable
