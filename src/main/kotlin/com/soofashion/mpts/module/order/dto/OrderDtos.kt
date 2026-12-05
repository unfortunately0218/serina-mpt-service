package com.soofashion.mpts.module.order.dto

import java.math.BigDecimal

/**
 * 下单请求
 */
data class PlaceOrderDTO(
    /** 下单商品列表 */
    val items: List<PlaceItem> = emptyList(),

    /** 收货人姓名 */
    val receiverName: String = "",

    /** 收货人手机号 */
    val receiverPhone: String = "",

    /** 收货地址 */
    val receiverAddress: String = "",

    /** 运费(可选，默认0) */
    val freight: BigDecimal? = null,

    /** 买家备注 */
    val remark: String? = null,

    /** 幂等号（同一买家下重复提交直接返回原订单） */
    val idempotencyKey: String = ""
) {
    data class PlaceItem(
        val skuId: Long = 0,
        val quantity: Int = 0
    )
}

/**
 * 取消订单请求
 */
data class CancelOrderDTO(
    val reason: String? = null
)

/**
 * 发货请求
 */
data class ShipOrderDTO(
    val shipCompany: String = "",
    val shipTrackingNo: String = ""
)

/**
 * 关闭订单请求
 */
data class CloseOrderDTO(
    val closeReason: String? = null
)

/**
 * 修改备注请求
 */
data class RemarkOrderDTO(
    val remark: String? = null
)

/**
 * 修改超时配置请求
 */
data class OrderConfigDTO(
    /** 超时时长(分钟) */
    val value: Long = 30
)
