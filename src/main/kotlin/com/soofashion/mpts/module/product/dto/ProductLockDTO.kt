package com.soofashion.mpts.module.product.dto

/**
 * 独占款 / 保留款设置入参
 */
data class ProductLockDTO(
    /** 款号 */
    val osn: String = "",

    /** 平台名称（必须为系统预设平台） */
    val platform: String = ""
)

/**
 * 批量设置独占 / 保留入参
 */
data class ProductLockBatchDTO(
    /** 款号列表 */
    val osns: List<String> = emptyList(),

    /** exclusive-独占 reserved-保留 */
    val kind: String = "reserved",

    /** set-设置 remove-移除 */
    val action: String = "set",

    /** 平台名称（设置时必填，移除时忽略） */
    val platform: String = ""
)

/**
 * 平台授权入参（platform 为空表示取消授权）
 */
data class ProductLockGrantDTO(
    val username: String = "",
    val platform: String? = null
)
