package com.soofashion.mpts.module.user.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.user.entity.SysPermissionEntity
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Select

@Mapper
interface SysPermissionMapper : BaseMapper<SysPermissionEntity> {

    @Select("SELECT * FROM sys_permission ORDER BY parent_id ASC, id ASC")
    fun selectAllOrdered(): List<SysPermissionEntity>
}
