package com.soofashion.mpts.module.user.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.user.entity.RsaKeyPairEntity
import org.apache.ibatis.annotations.Mapper

@Mapper
interface RsaKeyPairMapper : BaseMapper<RsaKeyPairEntity>