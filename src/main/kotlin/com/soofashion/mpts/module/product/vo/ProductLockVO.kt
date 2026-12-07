package com.soofashion.mpts.module.product.vo

import java.time.LocalDateTime

/**
 * 独占 / 保留标签
 */
data class ProductLockTagVO(
    /** 标签类型：EXCLUSIVE-独占款 RESERVED-保留款 */
    val kind: String = "",

    /** 平台名称（系统预设） */
    val platform: String = "",

    /** 设置人账号 */
    val creator: String = "",

    val createTime: LocalDateTime? = null
)

/**
 * 一个款的独占 / 保留信息
 */
data class ProductLockVO(
    /** 独占标签（一个款至多一个） */
    val exclusive: ProductLockTagVO? = null,

    /** 保留标签（一个款可多个，不同用户各一个） */
    val reserved: List<ProductLockTagVO> = emptyList()
)

/**
 * 独占/保留平台选项与当前用户的授权状态
 */
data class ProductLockPlatformVO(
    /** 当前用户可用的平台（超管为全部预设平台，普通用户为被授权的那一个） */
    val platforms: List<String> = emptyList(),

    /** 当前用户被授权的平台；为空表示尚未授权 */
    val lockedPlatform: String? = null,

    /** 是否允许设置独占/保留（超管或被授权用户为 true） */
    val canSet: Boolean = false,

    /** 是否超级管理员（不受平台授权限制） */
    val superAdmin: Boolean = false
)

/**
 * 平台授权记录
 */
data class ProductLockGrantVO(
    val username: String = "",
    val platform: String = "",
    val grantor: String? = null,
    val updateTime: LocalDateTime? = null
)

/**
 * 批量设置独占/保留的失败明细
 */
data class ProductLockBatchFailVO(
    val osn: String = "",
    val reason: String = ""
)

/**
 * 批量设置独占/保留的结果
 */
data class ProductLockBatchResultVO(
    val successCount: Int = 0,
    val failures: List<ProductLockBatchFailVO> = emptyList()
)
