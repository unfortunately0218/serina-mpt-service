package com.soofashion.mpts.module.system.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.system.entity.SysOperationLogEntity
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Select

@Mapper
interface SysOperationLogMapper : BaseMapper<SysOperationLogEntity> {

    @Select("SELECT DISTINCT module FROM sys_operation_log ORDER BY module")
    fun selectDistinctModules(): List<String>
}
