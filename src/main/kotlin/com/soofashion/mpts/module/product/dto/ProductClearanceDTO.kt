package com.soofashion.mpts.module.product.dto

/**
 * 创建 / 编辑清仓计划入参（仅草稿可编辑）
 */
data class ClearancePlanSaveDTO(
    /** 计划名称 */
    val name: String = "",

    /** 计划备注 */
    val remark: String = "",

    /** 审批人账号列表 */
    val approverUsernames: List<String> = emptyList(),

    /** 加入计划的款号列表 */
    val osns: List<String> = emptyList()
)

/**
 * 款级审批入参
 */
data class ClearanceApproveDTO(
    /** true-允许清仓 false-不允许清仓 */
    val approved: Boolean = true,

    /** 审批备注 */
    val remark: String = ""
)

/**
 * 款级批量审批入参
 */
data class ClearanceBatchApproveDTO(
    /** 本次审批的款记录 ID 列表 */
    val styleIds: List<Long> = emptyList(),

    /** true-允许清仓 false-不允许清仓 */
    val approved: Boolean = true,

    /** 审批备注，应用到本次全部款式 */
    val remark: String = ""
)
