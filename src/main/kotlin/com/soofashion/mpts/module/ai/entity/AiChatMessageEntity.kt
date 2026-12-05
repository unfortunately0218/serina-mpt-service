package com.soofashion.mpts.module.ai.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.time.LocalDateTime

@TableName("ai_chat_message")
data class AiChatMessageEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,
    var userId: Long = 0,
    var role: String = "user",
    var content: String? = null,
    var reasoning: String? = null,
    var searchInfo: String? = null,
    var attachments: String? = null,
    var status: String = "done",
    var deleted: Int = 0,
    var createTime: LocalDateTime? = null,
    var updateTime: LocalDateTime? = null
)
