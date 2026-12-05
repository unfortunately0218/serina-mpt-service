package com.soofashion.mpts.module.aikucun.dto

/** 一次商品列表同步的统计结果（内存态，重启后清空） */
data class AikucunProductSyncResult(
    val success: Boolean,
    val skipped: Boolean,
    val source: String,
    val startedAt: String,
    val finishedAt: String,
    val durationMs: Long,
    val pages: Int = 0,
    val fetched: Int = 0,
    val inserted: Int = 0,
    val updated: Int = 0,
    val message: String? = null
)

data class AikucunProductSyncStatusView(
    val running: Boolean,
    val lastResult: AikucunProductSyncResult? = null
)
