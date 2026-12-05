package com.soofashion.mpts.module.compass.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/** 监控批次选中的款式（款号粒度），与快照分离，重算时保留。 */
@TableName("compass_monitor_batch_style")
data class CompassMonitorBatchStyleEntity(

    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    var batchId: Long = 0,

    var osn: String = "",

    var createTime: LocalDateTime? = null
) : Serializable
