package com.soofashion.mpts.module.system.entity

import com.baomidou.mybatisplus.annotation.*
import java.time.LocalDateTime

@TableName("sys_config")
data class SysConfigEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,
    @TableField("config_key")
    var configKey: String? = null,
    @TableField("config_value")
    var configValue: String? = null,
    var remark: String? = null,
    @TableField(fill = FieldFill.INSERT)
    var createTime: LocalDateTime? = null,
    @TableField(fill = FieldFill.INSERT_UPDATE)
    var updateTime: LocalDateTime? = null
)