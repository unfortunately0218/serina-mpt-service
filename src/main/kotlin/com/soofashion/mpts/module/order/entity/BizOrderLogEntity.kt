package com.soofashion.mpts.module.order.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 数据库实体：biz_order_log 订单状态变更日志
 */
@TableName("biz_order_log")
data class BizOrderLogEntity(

    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 订单号 */
    var orderNo: String = "",

    /** 动作(place/cancel/timeout_cancel/pay/ship/confirm/close) */
    var action: String = "",

    /** 原状态 */
    var fromStatus: Int? = null,

    /** 目标状态 */
    var toStatus: Int? = null,

    /** 操作人 */
    var operator: String? = null,

    /** 备注 */
    var detail: String? = null,

    @TableField("create_time")
    var createTime: LocalDateTime? = null
) : Serializable
