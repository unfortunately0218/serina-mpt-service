package com.soofashion.mpts.module.order.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 聚水潭订单明细（一行 = 一个子订单商品行）
 */
@TableName("jst_order")
data class JstOrderEntity(
    @TableId(type = IdType.AUTO)
    val id: Long? = null,

    @TableField("internal_order_no")
    val internalOrderNo: String = "",

    @TableField("online_order_no")
    val onlineOrderNo: String = "",

    @TableField("shop_code")
    val shopCode: String = "",

    @TableField("shop_name")
    val shopName: String = "",

    @TableField("shop_short_name")
    val shopShortName: String = "",

    @TableField("order_time")
    val orderTime: LocalDateTime? = null,

    @TableField("buyer_account")
    val buyerAccount: String = "",

    @TableField("status")
    val status: String = "",

    @TableField("platform_site")
    val platformSite: String = "",

    @TableField("payment_time")
    val paymentTime: LocalDateTime? = null,

    @TableField("osn")
    val osn: String = "",

    @TableField("ship_time")
    val shipTime: LocalDateTime? = null,

    @TableField("product_code")
    val productCode: String = "",

    @TableField("quantity")
    val quantity: Int? = null,

    @TableField("unit_price")
    val unitPrice: BigDecimal? = null,

    @TableField("store_name")
    val storeName: String = "",

    @TableField("product_amount")
    val productAmount: BigDecimal? = null,

    @TableField("payable_amount")
    val payableAmount: BigDecimal? = null,

    @TableField("paid_amount")
    val paidAmount: BigDecimal? = null,

    @TableField("deduction_amount")
    val deductionAmount: BigDecimal? = null,

    @TableField("sub_order_no")
    val subOrderNo: String = "",

    @TableField("national_code")
    val nationalCode: String = "",

    @TableField("online_sub_order_no")
    val onlineSubOrderNo: String = "",

    @TableField("supplier")
    val supplier: String = "",

    @TableField("original_online_order_no")
    val originalOnlineOrderNo: String = "",

    @TableField("brand")
    val brand: String = "",

    @TableField("product_name")
    val productName: String = "",

    @TableField("color_spec")
    val colorSpec: String = "",

    @TableField("original_price")
    val originalPrice: BigDecimal? = null,

    @TableField("create_time")
    val createTime: LocalDateTime? = null,

    @TableField("update_time")
    val updateTime: LocalDateTime? = null
) : Serializable
