package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 清仓计划款式（product_clearance_plan_style）
 *
 * 一个款在一个计划中只有一条；审批状态：0-待审批 1-允许清仓 2-不允许清仓。
 */
@TableName("product_clearance_plan_style")
data class ProductClearancePlanStyleEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 计划ID */
    @TableField("plan_id")
    var planId: Long = 0,

    /** 款号 */
    var osn: String = "",

    /** 款名（加入计划时的快照） */
    @TableField("style_name")
    var styleName: String = "",

    /** 主货号（快照） */
    var msn: String? = null,

    /** 三级品类（快照） */
    var category: String = "",

    /** 市场价（快照） */
    @TableField("market_price")
    var marketPrice: BigDecimal = BigDecimal.ZERO,

    /** 销售价（快照） */
    @TableField("sale_price")
    var salePrice: BigDecimal = BigDecimal.ZERO,

    /** 0-待审批 1-允许清仓 2-不允许清仓 */
    var status: Int = 0,

    /** 审批人账号 */
    var approver: String? = null,

    /** 审批备注 */
    @TableField("approve_remark")
    var approveRemark: String = "",

    /** 审批时间 */
    @TableField("approve_time")
    var approveTime: LocalDateTime? = null,

    @TableField("create_time")
    var createTime: LocalDateTime? = null
) : Serializable
