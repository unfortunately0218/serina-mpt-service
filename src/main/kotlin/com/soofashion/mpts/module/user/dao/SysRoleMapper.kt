package com.soofashion.mpts.module.user.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.user.entity.SysRoleEntity
import org.apache.ibatis.annotations.Mapper

@Mapper
interface SysRoleMapper : BaseMapper<SysRoleEntity>
