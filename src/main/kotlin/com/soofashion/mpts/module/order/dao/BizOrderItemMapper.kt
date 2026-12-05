package com.soofashion.mpts.module.order.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.order.entity.BizOrderItemEntity
import org.apache.ibatis.annotations.Mapper

@Mapper
interface BizOrderItemMapper : BaseMapper<BizOrderItemEntity>
