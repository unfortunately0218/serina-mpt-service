package com.soofashion.mpts.module.user.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.time.LocalDateTime

@TableName("rsa_key_pair")
data class RsaKeyPairEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    @TableField("public_key")
    var publicKey: String? = null,

    @TableField("private_key")
    var privateKey: String? = null,

    @TableField("expire_time")
    var expireTime: LocalDateTime? = null,

    var used: Boolean? = false,

    @TableField("create_time")
    var createTime: LocalDateTime? = LocalDateTime.now()
)