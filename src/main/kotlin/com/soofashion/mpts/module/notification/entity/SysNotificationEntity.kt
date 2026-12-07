package com.soofashion.mpts.module.notification.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 站内通知（sys_notification）：一条记录只面向一个接收人。
 */
@TableName("sys_notification")
data class SysNotificationEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 接收人账号 */
    var username: String = "",

    /** 通知类型：clearance-清仓计划 */
    var type: String = "clearance",

    var title: String = "",

    var content: String = "",

    /** 点击后跳转的前端路由 */
    var link: String = "",

    /** 业务类型，用于撤回/删除时清理失效提醒 */
    @TableField("biz_type")
    var bizType: String = "",

    @TableField("biz_id")
    var bizId: Long? = null,

    /** 0-未读 1-已读 */
    @TableField("read_flag")
    var readFlag: Int = 0,

    @TableField("read_time")
    var readTime: LocalDateTime? = null,

    @TableField("create_time")
    var createTime: LocalDateTime? = null
) : Serializable
