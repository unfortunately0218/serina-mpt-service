package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 清仓计划（product_clearance_plan）
 *
 * 状态：0-草稿 1-审批中 2-待推进（全部款已审核） 3-已推进
 */
@TableName("product_clearance_plan")
data class ProductClearancePlanEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 计划名称 */
    var name: String = "",

    /** 0-草稿 1-审批中 2-待推进 3-已推进 */
    var status: Int = 0,

    /** 备注 */
    var remark: String = "",

    /** 创建人ID */
    @TableField("creator_id")
    var creatorId: Long? = null,

    /** 创建人账号 */
    var creator: String = "",

    @TableField("create_time")
    var createTime: LocalDateTime? = null,

    @TableField("update_time")
    var updateTime: LocalDateTime? = null,

    /** 提交审批时间 */
    @TableField("submit_time")
    var submitTime: LocalDateTime? = null,

    /** 推进时间 */
    @TableField("start_time")
    var startTime: LocalDateTime? = null
) : Serializable
