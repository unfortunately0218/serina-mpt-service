package com.soofashion.mpts.module.compass.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 款式手动标签（批次 + 款号维度，重算快照时保留）。
 */
@TableName("compass_monitor_style_tag")
data class CompassMonitorStyleTagEntity(

    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    var batchId: Long = 0,

    var osn: String = "",

    var tag: String = "",

    var createdBy: String = "",

    var createTime: LocalDateTime? = null
) : Serializable
