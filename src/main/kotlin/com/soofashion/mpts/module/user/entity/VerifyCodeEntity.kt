package com.soofashion.mpts.module.user.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.time.LocalDateTime

@TableName("verify_code")
data class VerifyCodeEntity(
    @TableId(type = IdType.AUTO)
    val id: Long? = null,
    val code: String,
    @TableField("contact_id")
    val contactId: String,
    @TableField("contact_type")
    val contactType: ContactType,
    @TableField("create_time")
    val createTime: LocalDateTime? = LocalDateTime.now(),
    @TableField("expire_time")
    val expireTime: LocalDateTime,
    val used: Boolean = false
) {
    enum class ContactType(val value: String) {
        EMAIL("email"),
        PHONE("phone")
    }
}
