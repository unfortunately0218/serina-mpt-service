package com.soofashion.mpts.module.product.vo

import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 清仓计划列表/详情头
 */
data class ClearancePlanVO(
    val id: Long = 0,
    val name: String = "",
    /** 0-草稿 1-审批中 2-待推进 3-已推进 */
    val status: Int = 0,
    val remark: String = "",
    val creator: String = "",
    val creatorId: Long? = null,
    val approvers: List<ClearanceApproverVO> = emptyList(),
    val styleCount: Int = 0,
    val approvedCount: Int = 0,
    val rejectedCount: Int = 0,
    val pendingCount: Int = 0,
    /** 计划内全部款的可售库存合计（主仓 + 进货仓 + 天猫仓 + 云仓） */
    val stockQty: Int = 0,
    val canEdit: Boolean = false,
    val canSubmit: Boolean = false,
    /** 审批中且为创建者本人时可撤回提交 */
    val canWithdraw: Boolean = false,
    val canStart: Boolean = false,
    /** 任何状态都允许删除，入口由删除权限控制 */
    val canDelete: Boolean = false,
    /** 当前用户是否为该计划审批人 */
    val canApprove: Boolean = false,
    val createTime: LocalDateTime? = null,
    val submitTime: LocalDateTime? = null,
    val startTime: LocalDateTime? = null
) : Serializable

data class ClearanceApproverVO(
    val username: String = "",
    val nickname: String = ""
) : Serializable

data class ClearancePlanDetailVO(
    val plan: ClearancePlanVO = ClearancePlanVO(),
    val styles: List<ClearanceStyleVO> = emptyList()
) : Serializable

/**
 * 计划内款式及审批状态
 */
data class ClearanceStyleVO(
    val id: Long = 0,
    val planId: Long = 0,
    val osn: String = "",
    val styleName: String = "",
    val msn: String? = null,
    val category: String = "",
    val brandSn: String = "",
    val brandName: String = "",
    val supplier: String = "",
    val supplierCode: String = "",
    /** 季节（按款号推导） */
    val season: String = "",
    val tags: List<String> = emptyList(),
    /** 封面图（原图 / 缩略图） */
    val imageUrl: String? = null,
    val thumbUrl: String? = null,
    val marketPrice: BigDecimal = BigDecimal.ZERO,
    val salePrice: BigDecimal = BigDecimal.ZERO,
    /** 0-待审批 1-允许清仓 2-不允许清仓（由全部审批人的记录推导） */
    val status: Int = 0,
    /** 可售库存：箱及仓位（主仓 + 进货仓 + 天猫仓）+ 云仓 */
    val stockQty: Int = 0,
    /** 有库存的颜色及库存 */
    val colors: List<ClearanceStyleColorVO> = emptyList(),
    /** 各审批人的审批记录 */
    val approvals: List<ClearanceStyleApprovalVO> = emptyList(),
    /** 最近一次审批人 / 备注 / 时间（兼容旧展示） */
    val approver: String? = null,
    val approveRemark: String = "",
    val approveTime: LocalDateTime? = null
) : Serializable

/** 款内颜色库存 */
data class ClearanceStyleColorVO(
    val color: String = "",
    val stock: Int = 0
) : Serializable

/** 单个审批人的审批记录 */
data class ClearanceStyleApprovalVO(
    val username: String = "",
    val nickname: String = "",
    /** true-允许清仓 false-不允许清仓 */
    val approved: Boolean = true,
    val remark: String = "",
    val approveTime: LocalDateTime? = null
) : Serializable

/**
 * 选款弹窗中的款式选项（按款号一行）
 */
data class ClearanceStyleOptionVO(
    val osn: String = "",
    val styleName: String = "",
    val msn: String? = null,
    val category: String = "",
    val imageUrl: String? = null,
    val thumbUrl: String? = null,
    /** 独占平台，未设置为 null */
    val exclusivePlatform: String? = null,
    /** 保留平台列表（非空即存在保留款） */
    val reservedPlatforms: List<String> = emptyList(),
    /** 已在其它未完成清仓计划中的计划名称 */
    val activePlanName: String? = null,
    /** 是否可选择：独占款 / 保留款 / 已在其它清仓计划中均不可选 */
    val selectable: Boolean = true,
    /** 不可选择原因文案 */
    val disabledReason: String = ""
) : Serializable
