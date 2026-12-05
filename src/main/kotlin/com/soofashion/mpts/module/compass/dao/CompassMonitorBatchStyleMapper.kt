package com.soofashion.mpts.module.compass.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.compass.dto.BatchStyleCountRow
import com.soofashion.mpts.module.compass.entity.CompassMonitorBatchStyleEntity
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import java.time.LocalDateTime

@Mapper
interface CompassMonitorBatchStyleMapper : BaseMapper<CompassMonitorBatchStyleEntity> {

    @Select(
        """
        <script>
        SELECT batch_id AS batchId, COUNT(*) AS cnt
        FROM compass_monitor_batch_style
        WHERE batch_id IN
        <foreach collection="batchIds" item="id" open="(" separator="," close=")">#{id}</foreach>
        GROUP BY batch_id
        </script>
        """
    )
    fun countByBatchIds(@Param("batchIds") batchIds: List<Long>): List<BatchStyleCountRow>

    /**
     * 各批次已选款式在罗盘数据中对应的货号数。
     * 先从选款表取去重款号再走 (osn, stat_date, msn) 覆盖索引回查罗盘，
     * 避免以罗盘大表为驱动，也避免逐行回表。
     */
    @Select(
        """
        <script>
        SELECT b.batch_id AS batchId, COUNT(DISTINCT s.msn) AS cnt
        FROM (
          SELECT DISTINCT batch_id, osn
          FROM compass_monitor_batch_style
          WHERE batch_id IN
          <foreach collection="batchIds" item="id" open="(" separator="," close=")">#{id}</foreach>
        ) b
        JOIN compass_sku_sales s ON s.osn = b.osn
        WHERE s.msn IS NOT NULL AND s.msn &lt;&gt; ''
        GROUP BY b.batch_id
        </script>
        """
    )
    fun countMsnByBatchIds(@Param("batchIds") batchIds: List<Long>): List<BatchStyleCountRow>

    @Insert(
        """
        <script>
        INSERT INTO compass_monitor_batch_style (batch_id, osn, create_time)
        VALUES
        <foreach collection="osns" item="osn" separator=",">
          (#{batchId}, #{osn}, #{now})
        </foreach>
        </script>
        """
    )
    fun batchInsert(
        @Param("batchId") batchId: Long,
        @Param("osns") osns: List<String>,
        @Param("now") now: LocalDateTime
    ): Int
}
