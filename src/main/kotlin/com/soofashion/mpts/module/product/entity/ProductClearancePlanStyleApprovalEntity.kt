package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 清仓计划款级审批记录（product_clearance_plan_style_approval）
 *
 * 一个款 × 一个审批人只有一条记录；款的整体状态由计划内全部审批人的记录推导：
 * 任一审批人拒绝 → 不允许清仓；全部审批人允许 → 允许清仓；否则待审批。
 */
@TableName("product_clearance_plan_style_approval")
data class ProductClearancePlanStyleApprovalEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 计划ID */
    @TableField("plan_id")
    var planId: Long = 0,

    /** 清仓款式ID */
    @TableField("style_id")
    var styleId: Long = 0,

    /** 款号 */
    var osn: String = "",

    /** 审批人账号 */
    var username: String = "",

    /** 审批人昵称快照 */
    var nickname: String = "",

    /** 1-允许清仓 0-不允许清仓 */
    var approved: Boolean = true,

    /** 审批备注 */
    var remark: String = "",

    /** 审批时间 */
    @TableField("approve_time")
    var approveTime: LocalDateTime = LocalDateTime.now()
) : Serializable
