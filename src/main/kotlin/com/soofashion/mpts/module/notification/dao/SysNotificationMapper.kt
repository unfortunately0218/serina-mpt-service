package com.soofashion.mpts.module.notification.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.notification.entity.SysNotificationEntity
import org.apache.ibatis.annotations.Mapper

@Mapper
interface SysNotificationMapper : BaseMapper<SysNotificationEntity>
