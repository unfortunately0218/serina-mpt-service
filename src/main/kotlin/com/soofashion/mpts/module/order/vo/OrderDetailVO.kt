package com.soofashion.mpts.module.order.vo

import com.soofashion.mpts.module.order.entity.BizOrderEntity
import com.soofashion.mpts.module.order.entity.BizOrderItemEntity
import com.soofashion.mpts.module.order.entity.BizOrderLogEntity

/**
 * 订单详情（含明细与状态日志，管理端/买家详情共用）
 */
data class OrderDetailVO(
    val order: BizOrderEntity,
    val items: List<BizOrderItemEntity> = emptyList(),
    val logs: List<BizOrderLogEntity> = emptyList()
)
