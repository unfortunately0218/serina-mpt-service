package com.soofashion.mpts.module.user.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName

@TableName("sys_permission")
data class SysPermissionEntity(
    @TableId(type = IdType.AUTO)
    val id: Long? = null,
    val parentId: Long = 0,
    val name: String,
    val code: String,
    val type: Int? = null,
    val path: String? = null,
    val status: Int = 1
)
