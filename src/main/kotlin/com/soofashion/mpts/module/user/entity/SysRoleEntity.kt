package com.soofashion.mpts.module.user.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName

@TableName("sys_role")
data class SysRoleEntity(
    @TableId(type = IdType.AUTO)
    val id: Long? = null,
    val roleName: String,
    val roleCode: String,
    /** 身份等级：0 最高，数字越大权限越小 */
    val roleLevel: Int = 10,
    val description: String? = null
)