package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 清仓计划审批人（product_clearance_plan_approver）
 */
@TableName("product_clearance_plan_approver")
data class ProductClearancePlanApproverEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 计划ID */
    @TableField("plan_id")
    var planId: Long = 0,

    /** 审批人账号 */
    var username: String = "",

    /** 审批人昵称（快照） */
    var nickname: String = "",

    @TableField("create_time")
    var createTime: LocalDateTime? = null
) : Serializable
