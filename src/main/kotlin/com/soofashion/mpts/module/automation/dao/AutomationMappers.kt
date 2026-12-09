package com.soofashion.mpts.module.automation.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.automation.entity.AutomationLibraryEntity
import com.soofashion.mpts.module.automation.entity.AutomationRunLogEntity
import com.soofashion.mpts.module.automation.entity.AutomationScheduleEntity
import com.soofashion.mpts.module.automation.entity.AutomationScriptEntity
import com.soofashion.mpts.module.automation.entity.AutomationShareEntity
import org.apache.ibatis.annotations.Mapper

@Mapper
interface AutomationScriptMapper : BaseMapper<AutomationScriptEntity>

@Mapper
interface AutomationLibraryMapper : BaseMapper<AutomationLibraryEntity>

@Mapper
interface AutomationShareMapper : BaseMapper<AutomationShareEntity>

@Mapper
interface AutomationScheduleMapper : BaseMapper<AutomationScheduleEntity>

@Mapper
interface AutomationRunLogMapper : BaseMapper<AutomationRunLogEntity>
