package com.soofashion.mpts.module.order.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.order.entity.JstOrderEntity
import org.apache.ibatis.annotations.Mapper

@Mapper
interface JstOrderMapper : BaseMapper<JstOrderEntity>
