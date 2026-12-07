package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 用户的独占/保留平台偏好（product_lock_platform_pref）
 *
 * 首次设置独占或保留时确定平台，之后只能用同一平台，不可自行输入。
 */
@TableName("product_lock_platform_pref")
data class ProductLockPlatformPrefEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 账号 */
    var creator: String = "",

    /** 锁定的平台名称 */
    var platform: String = "",

    @TableField("create_time")
    var createTime: LocalDateTime? = null,

    @TableField("update_time")
    var updateTime: LocalDateTime? = null
) : Serializable
