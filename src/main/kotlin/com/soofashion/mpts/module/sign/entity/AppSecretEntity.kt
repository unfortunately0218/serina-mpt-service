package com.soofashion.mpts.module.sign.entity

import com.baomidou.mybatisplus.annotation.*
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 数据库实体：app_secret 表
 */
@TableName("app_secret")
data class AppSecretEntity(

    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 客户端唯一标识 */
    var appId: String? = null,

    /** 签名密钥（AES 加密存储） */
    var appSecret: String? = null,

    /** 是否启用 1=启用 0=禁用 */
    var enabled: Int? = null,

    /** 密钥版本，用于密钥轮换 */
    @TableField("secret_version")
    var secretVersion: Int? = null,

    /** 密钥过期时间，NULL = 永久有效 */
    @TableField("expire_time")
    var expireTime: LocalDateTime? = null,

    /** 创建时间 */
    @TableField(fill = FieldFill.INSERT)
    var createTime: LocalDateTime? = null,

    /** 更新时间 */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    var updateTime: LocalDateTime? = null
) : Serializable