package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 独占 / 保留平台授权（product_lock_platform_grant）
 *
 * 平台只能由拥有「分配用户角色」权限的管理员指定，一个用户至多一个平台；
 * 普通用户只能在被授权的平台上设置独占 / 保留标签，未授权则不能设置。
 */
@TableName("product_lock_platform_grant")
data class ProductLockPlatformGrantEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 账号 */
    var username: String = "",

    /** 授权平台名称 */
    var platform: String = "",

    /** 授权人账号 */
    var grantor: String? = null,

    @TableField("create_time")
    var createTime: LocalDateTime? = null,

    @TableField("update_time")
    var updateTime: LocalDateTime? = null
) : Serializable
