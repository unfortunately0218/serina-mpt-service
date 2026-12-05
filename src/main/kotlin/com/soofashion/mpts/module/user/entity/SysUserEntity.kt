package com.soofashion.mpts.module.user.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.time.LocalDateTime

@TableName("sys_user")
data class SysUserEntity(
    @TableId(type = IdType.AUTO)
    val id: Long? = null,
    val username: String,
    val password: String,
    val nickname: String? = null,
    val phone: String? = null,
    val email: String? = null,
    /** 头像存储 key（展示经 FileStorageService.resolveUrl 解析） */
    val avatar: String? = null,
    /** 当前账号个人隐藏的菜单路径（JSON 数组） */
    val hiddenMenuPaths: String? = null,
    val enabled: Int = 1,
    val createTime: LocalDateTime? = null,
    val updateTime: LocalDateTime? = null
)