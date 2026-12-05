package com.soofashion.mpts.module.order.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.order.entity.BizOrderEntity
import org.apache.ibatis.annotations.Mapper

@Mapper
interface BizOrderMapper : BaseMapper<BizOrderEntity>
