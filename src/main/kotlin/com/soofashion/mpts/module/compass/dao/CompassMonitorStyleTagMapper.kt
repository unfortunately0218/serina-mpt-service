package com.soofashion.mpts.module.compass.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.compass.entity.CompassMonitorStyleTagEntity
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select

@Mapper
interface CompassMonitorStyleTagMapper : BaseMapper<CompassMonitorStyleTagEntity> {

    @Select(
        """
        SELECT DISTINCT tag
        FROM compass_monitor_style_tag
        WHERE batch_id = #{batchId}
        ORDER BY tag
        """
    )
    fun selectDistinctTags(@Param("batchId") batchId: Long): List<String>

    @Select(
        """
        SELECT osn
        FROM compass_monitor_style_tag
        WHERE batch_id = #{batchId} AND tag = #{tag}
        """
    )
    fun selectOsnByTag(
        @Param("batchId") batchId: Long,
        @Param("tag") tag: String
    ): List<String>
}
