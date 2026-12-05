package com.soofashion.mpts.module.aikucun.dto

import com.soofashion.mpts.module.aikucun.entity.AikucunOrderEntity
import com.soofashion.mpts.module.aikucun.entity.AikucunOrderItemEntity

/** 手动/定时同步触发结果 */
data class AikucunOrderSyncTriggerResult(
    val started: Boolean,
    val message: String
)

/** 一次同步的统计结果（内存态，重启后清空） */
data class AikucunOrderSyncResult(
    val success: Boolean,
    val mode: String,
    val source: String,
    val startedAt: String,
    val finishedAt: String,
    val durationMs: Long,
    val windows: Int,
    val pages: Int,
    val fetched: Int,
    val inserted: Int,
    val updated: Int,
    val message: String? = null
)

/** 同步状态：running + Redis 游标 + 最近一次结果 */
data class AikucunOrderSyncStatusView(
    val running: Boolean,
    val lastSyncTime: Long?,
    val lastSyncText: String?,
    val cursorKey: String,
    val lastResult: AikucunOrderSyncResult?
)

/** 订单详情（主表 + 商品明细） */
data class AikucunOrderDetailVO(
    val order: AikucunOrderEntity,
    val items: List<AikucunOrderItemEntity>
)
