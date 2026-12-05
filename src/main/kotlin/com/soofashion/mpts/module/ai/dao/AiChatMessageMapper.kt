package com.soofashion.mpts.module.ai.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.ai.entity.AiChatMessageEntity
import org.apache.ibatis.annotations.Mapper

@Mapper
interface AiChatMessageMapper : BaseMapper<AiChatMessageEntity>
