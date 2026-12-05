package com.soofashion.mpts.module.storage.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.storage.entity.FileStorageRecordEntity
import org.apache.ibatis.annotations.Mapper

@Mapper
interface FileStorageRecordMapper : BaseMapper<FileStorageRecordEntity>
