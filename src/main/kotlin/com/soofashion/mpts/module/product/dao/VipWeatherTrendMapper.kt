package com.soofashion.mpts.module.product.dao

import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import java.time.LocalDate

/**
 * 天气销售趋势：按统计日期聚合罗盘货号销售明细。
 *
 * 口径与罗盘单品分析一致：
 * - 点击率 = SUM(detail_uv) / SUM(exposure_uv)
 * - 转化率 = SUM(sales_qty) / SUM(detail_uv)
 */
@Mapper
interface VipWeatherTrendMapper {

    @Select(
        """
        <script>
        SELECT stat_date AS stat_date,
               COALESCE(SUM(sales_amount), 0) AS sales_amount,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(exposure_uv), 0) AS exposure_uv,
               COALESCE(SUM(detail_uv), 0) AS detail_uv
        FROM compass_sku_sales
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
          AND msn IS NOT NULL AND msn != ''
        <if test="osns != null and osns.size() > 0">
          AND osn IN
          <foreach collection="osns" item="osn" open="(" separator="," close=")">#{osn}</foreach>
        </if>
        <if test="msns != null and msns.size() > 0">
          AND msn IN
          <foreach collection="msns" item="msn" open="(" separator="," close=")">#{msn}</foreach>
        </if>
        <if test="categories != null and categories.size() > 0">
          AND category_name IN
          <foreach collection="categories" item="category" open="(" separator="," close=")">#{category}</foreach>
        </if>
        GROUP BY stat_date
        ORDER BY stat_date
        </script>
        """
    )
    fun selectDaily(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("osns") osns: List<String>?,
        @Param("msns") msns: List<String>?,
        @Param("categories") categories: List<String>?
    ): List<Map<String, Any?>>

    /** 罗盘销售数据的最新日期，用于页面默认结束日期，避免把尚未导入的日期展示成 0 */
    @Select("SELECT MAX(stat_date) FROM compass_sku_sales")
    fun selectMaxStatDate(): LocalDate?
}
