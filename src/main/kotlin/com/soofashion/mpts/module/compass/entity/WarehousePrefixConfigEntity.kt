package com.soofashion.mpts.module.compass.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

@TableName("warehouse_prefix_config")
data class WarehousePrefixConfigEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    var prefix: String = "",

    @TableField("warehouse_name")
    var warehouseName: String = "",

    var remark: String = "",

    @TableField("create_time")
    var createTime: LocalDateTime? = null,

    @TableField("update_time")
    var updateTime: LocalDateTime? = null
) : Serializable
