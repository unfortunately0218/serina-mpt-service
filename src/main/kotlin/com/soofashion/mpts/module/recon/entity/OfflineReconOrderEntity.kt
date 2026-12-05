package com.soofashion.mpts.module.recon.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 线下业务对账明细：一行对应原始表一条发货记录，或一条手工调货记录。
 */
@TableName("offline_recon_order")
data class OfflineReconOrderEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    var batchId: Long = 0,
    var period: String = "",

    /** TMALL / VIP / OTHER */
    var platform: String = "",

    /** SHOP 衣销易发货 / MANUAL 手工调货 */
    var sourceType: String = "SHOP",

    var shopOrderNo: String = "",
    var outboundNo: String = "",
    var originOrderNo: String = "",
    var storeName: String = "",

    var payTime: LocalDateTime? = null,
    var dispatchTime: LocalDateTime? = null,
    var shipTime: LocalDateTime? = null,

    var orderStatus: String = "",
    var warehouse: String = "",
    var mall: String = "",

    var receiver: String = "",
    var phone: String = "",
    var address: String = "",

    var styleNo: String = "",
    var quantity: Int = 1,
    var orderTotal: BigDecimal = BigDecimal.ZERO,

    var expressCompany: String = "",
    var expressNo: String = "",
    var expressStatus: String = "",

    /** MATCHED / NOT_FOUND / DUPLICATE / EXCLUDED */
    var matchStatus: String = "",
    var platformStatus: String = "",

    /** NONE / PARTIAL / REFUNDED / UNKNOWN */
    var refundStatus: String = "UNKNOWN",

    /** 原始表订单状态为拒绝/已取消：仅记录，不参与计算 */
    var excluded: Boolean = false,
    var refunded: Boolean = false,

    var payableAmount: BigDecimal = BigDecimal.ZERO,
    var paidAmount: BigDecimal = BigDecimal.ZERO,
    var refundAmount: BigDecimal = BigDecimal.ZERO,
    var finalPaidAmount: BigDecimal = BigDecimal.ZERO,

    /** 店长提成比例（0~2），导入时取门店配置，未配置取默认 0.05 */
    var commissionRate: BigDecimal = OfflineReconStoreEntity.DEFAULT_COMMISSION_RATE,
    var commissionAmount: BigDecimal = BigDecimal.ZERO,

    var remark: String = "",
    var createTime: LocalDateTime? = null
) : Serializable
