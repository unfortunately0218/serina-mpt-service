package com.soofashion.mpts.module.compass.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.compass.entity.CompassMsnShelfEntity
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select

@Mapper
interface CompassMsnShelfMapper : BaseMapper<CompassMsnShelfEntity> {

    /**
     * 批量 upsert 首次上架时间：同一货号重新上架时导出值可能不同，保留更早的一次。
     */
    @Insert(
        """
        <script>
        INSERT INTO compass_msn_shelf (msn, first_shelf_time, batch_no, updated_at)
        VALUES
        <foreach collection="list" item="r" separator=",">
          (#{r.msn}, #{r.firstShelfTime}, #{r.batchNo}, #{r.updatedAt})
        </foreach>
        ON DUPLICATE KEY UPDATE
          first_shelf_time = IFNULL(LEAST(first_shelf_time, VALUES(first_shelf_time)), VALUES(first_shelf_time)),
          batch_no = VALUES(batch_no),
          updated_at = VALUES(updated_at)
        </script>
        """
    )
    fun batchUpsert(@Param("list") list: List<CompassMsnShelfEntity>): Int

    @Select(
        """
        <script>
        SELECT msn AS msn, first_shelf_time AS first_shelf_time
        FROM compass_msn_shelf
        WHERE msn IN
        <foreach collection="msns" item="msn" open="(" separator="," close=")">#{msn}</foreach>
        </script>
        """
    )
    fun selectByMsns(@Param("msns") msns: List<String>): List<CompassMsnShelfEntity>
}
