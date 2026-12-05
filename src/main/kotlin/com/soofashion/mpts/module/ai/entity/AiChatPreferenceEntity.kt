package com.soofashion.mpts.module.ai.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.time.LocalDateTime

@TableName("ai_chat_preference")
data class AiChatPreferenceEntity(
    @TableId(type = IdType.INPUT)
    var userId: Long = 0,
    var thinking: Int = 1,
    var webSearch: Int = 1,
    var updateTime: LocalDateTime? = null
)
