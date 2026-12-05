package com.soofashion.mpts.module.mcp.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.mcp.entity.McpTokenEntity
import org.apache.ibatis.annotations.Mapper

@Mapper
interface McpTokenMapper : BaseMapper<McpTokenEntity>
