package com.soofashion.mpts.module.sign.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.sign.entity.AppSecretEntity
import org.apache.ibatis.annotations.Mapper

@Mapper
interface AppSecretMapper : BaseMapper<AppSecretEntity>