package com.soofashion.mpts.module.compass.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.compass.dto.CodeFirstDateRow
import com.soofashion.mpts.module.compass.dto.MonitorMsnAggregateRow
import com.soofashion.mpts.module.compass.dto.MonitorStyleAggregateRow
import com.soofashion.mpts.module.compass.dto.MonitorStyleCodeMatch
import com.soofashion.mpts.module.compass.dto.MonitorStyleOptionAggregate
import com.soofashion.mpts.module.compass.dto.MonitorStyleOptionView
import com.soofashion.mpts.module.compass.dto.MonitorStyleSummaryView
import com.soofashion.mpts.module.compass.entity.CompassMonitorStyleEntity
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import java.time.LocalDate

@Mapper
interface CompassMonitorStyleMapper : BaseMapper<CompassMonitorStyleEntity> {

    /**
     * 按款号聚合统计区间内的罗盘明细；品类名称缺失归入「未分类」。
     * 款式名称/图片取区间内任意一条非空值（近似展示）。
     */
    @Select(
        """
        SELECT
          osn AS osn,
          COALESCE(MAX(NULLIF(product_name, '')), '') AS style_name,
          MAX(image_url) AS image_url,
          MAX(category_id) AS category_id,
          COALESCE(MAX(NULLIF(category_name, '')), '未分类') AS category_name,
          COUNT(DISTINCT msn) AS msn_count,
          COUNT(DISTINCT stat_date) AS active_days,
          COALESCE(SUM(exposure_uv), 0) AS exposure_uv,
          COALESCE(SUM(detail_uv), 0) AS detail_uv,
          COALESCE(SUM(favorite_count), 0) AS favorite_count,
          COALESCE(SUM(cart_uv), 0) AS cart_uv,
          COALESCE(SUM(sales_qty), 0) AS sales_qty,
          COALESCE(SUM(sales_amount), 0) AS sales_amount
        FROM compass_sku_sales FORCE INDEX(idx_date)
        WHERE stat_date >= #{startDate} AND stat_date <= #{endDate}
          AND osn IS NOT NULL AND osn <> ''
        GROUP BY osn
        """
    )
    fun selectAggregates(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate
    ): List<MonitorStyleAggregateRow>

    /** 统计区间内实际有数据的天数（用于日均销量） */
    @Select(
        """
        SELECT COUNT(DISTINCT stat_date)
        FROM compass_sku_sales
        WHERE stat_date >= #{startDate} AND stat_date <= #{endDate}
        """
    )
    fun selectDataDays(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate
    ): Int?

    /** 起始日期之后罗盘最新统计日期（持续监控的数据截止） */
    @Select(
        """
        SELECT MAX(stat_date)
        FROM compass_sku_sales
        WHERE stat_date >= #{startDate}
        """
    )
    fun selectMaxStatDate(@Param("startDate") startDate: LocalDate): LocalDate?

    /** 选款候选：按款号聚合，分页返回 */
    @Select(
        """
        <script>
        SELECT s.osn AS osn,
               COALESCE(MIN(s.msn), '') AS msn,
               COALESCE(MAX(NULLIF(s.product_name, '')), '') AS style_name,
               MAX(s.image_url) AS image_url,
               MAX(s.category_id) AS category_id,
               COALESCE(MAX(NULLIF(s.category_name, '')), '未分类') AS category_name,
               COUNT(DISTINCT s.msn) AS msn_count,
               DATE_FORMAT(MAX(s.stat_date), '%Y-%m-%d') AS last_stat_date
        FROM compass_sku_sales s FORCE INDEX(idx_date)
        WHERE s.osn IS NOT NULL AND s.osn &lt;&gt; ''
        <if test="keyword != null and keyword != ''">
          AND (s.osn LIKE CONCAT('%', #{keyword}, '%') OR s.product_name LIKE CONCAT('%', #{keyword}, '%'))
        </if>
        <if test="category != null and category != ''">
          AND s.category_name = #{category}
        </if>
        GROUP BY s.osn
        ORDER BY MAX(s.stat_date) DESC, s.osn
        LIMIT #{offset}, #{pageSize}
        </script>
        """
    )
    fun pageStyleOptions(
        @Param("keyword") keyword: String?,
        @Param("category") category: String?,
        @Param("offset") offset: Long,
        @Param("pageSize") pageSize: Long
    ): List<MonitorStyleOptionView>

    /**
     * 选款候选分页（无搜索条件）：只取款号与最后统计日，让 MySQL 走
     * idx_osn_stat 的分组跳跃扫描；货号数仅对当前页的款号补算。
     */
    @Select(
        """
        SELECT osn AS osn,
               MAX(stat_date) AS last_date
        FROM compass_sku_sales FORCE INDEX(idx_osn_stat)
        WHERE osn IS NOT NULL AND osn <> ''
        GROUP BY osn
        ORDER BY MAX(stat_date) DESC, osn
        LIMIT #{offset}, #{pageSize}
        """
    )
    fun pageStyleOptionAggregates(
        @Param("offset") offset: Long,
        @Param("pageSize") pageSize: Long
    ): List<MonitorStyleOptionAggregate>

    /** 仅对当前页款号统计货号数与代表货号 */
    @Select(
        """
        <script>
        SELECT osn AS osn,
               COALESCE(MIN(msn), '') AS msn,
               COUNT(DISTINCT msn) AS msn_count
        FROM compass_sku_sales FORCE INDEX(idx_osn_stat)
        WHERE osn IN
        <foreach collection="osns" item="osn" open="(" separator="," close=")">#{osn}</foreach>
        GROUP BY osn
        </script>
        """
    )
    fun selectStyleOptionStatsByOsns(@Param("osns") osns: List<String>): List<MonitorStyleOptionAggregate>

    /** 按 (款号, 最后统计日) 批量补齐选款候选的展示信息，仅回表少量行 */
    @Select(
        """
        <script>
        SELECT s.osn AS osn,
               COALESCE(MAX(NULLIF(s.product_name, '')), '') AS style_name,
               MAX(s.image_url) AS image_url,
               MAX(s.category_id) AS category_id,
               COALESCE(MAX(NULLIF(s.category_name, '')), '未分类') AS category_name
        FROM (
          <foreach collection="rows" item="r" separator=" UNION ALL ">
            SELECT #{r.osn} AS osn, #{r.lastDate} AS last_date
          </foreach>
        ) p
        JOIN compass_sku_sales s FORCE INDEX(idx_osn_stat)
          ON s.osn = p.osn AND s.stat_date = p.last_date
        GROUP BY s.osn
        </script>
        """
    )
    fun selectStyleInfoByLastDates(
        @Param("rows") rows: List<MonitorStyleOptionAggregate>
    ): List<MonitorStyleOptionView>

    /** 选款候选总数（用 COUNT(DISTINCT) 避免 GROUP BY 派生表在关键词搜索时耗时过长） */
    @Select(
        """
        <script>
        SELECT COUNT(DISTINCT s.osn)
        FROM compass_sku_sales s
        WHERE s.osn IS NOT NULL AND s.osn &lt;&gt; ''
        <if test="keyword != null and keyword != ''">
          AND (s.osn LIKE CONCAT('%', #{keyword}, '%') OR s.product_name LIKE CONCAT('%', #{keyword}, '%'))
        </if>
        <if test="category != null and category != ''">
          AND s.category_name = #{category}
        </if>
        </script>
        """
    )
    fun countStyleOptions(
        @Param("keyword") keyword: String?,
        @Param("category") category: String?
    ): Long

    /** 按款号批量查询候选信息（编辑批次回显已选款式） */
    @Select(
        """
        <script>
        SELECT s.osn AS osn,
               COALESCE(MIN(s.msn), '') AS msn,
               COALESCE(MAX(NULLIF(s.product_name, '')), '') AS style_name,
               MAX(s.image_url) AS image_url,
               MAX(s.category_id) AS category_id,
               COALESCE(MAX(NULLIF(s.category_name, '')), '未分类') AS category_name,
               COUNT(DISTINCT s.msn) AS msn_count,
               DATE_FORMAT(MAX(s.stat_date), '%Y-%m-%d') AS last_stat_date
        FROM compass_sku_sales s
        WHERE s.osn IN
        <foreach collection="osns" item="osn" open="(" separator="," close=")">#{osn}</foreach>
        GROUP BY s.osn
        </script>
        """
    )
    fun selectStyleOptionsByOsns(@Param("osns") osns: List<String>): List<MonitorStyleOptionView>

    /** 批量添加款式：按款号或货号命中，返回对应款号 */
    @Select(
        """
        <script>
        SELECT DISTINCT osn AS osn, COALESCE(msn, '') AS msn
        FROM compass_sku_sales
        WHERE osn IS NOT NULL AND osn &lt;&gt; ''
          AND (
            osn IN
            <foreach collection="codes" item="code" open="(" separator="," close=")">#{code}</foreach>
            OR msn IN
            <foreach collection="codes" item="code" open="(" separator="," close=")">#{code}</foreach>
          )
        </script>
        """
    )
    fun selectCodeMatches(@Param("codes") codes: List<String>): List<MonitorStyleCodeMatch>

    /**
     * 款号首次上架日期：优先取罗盘导出的「首次上架时间」(compass_msn_shelf)，
     * 老数据没有该字段时回退到最早统计日期。全局取 MIN，不受监控起始日期限制。
     */
    @Select(
        """
        <script>
        SELECT s.osn AS code,
               MIN(COALESCE(DATE(sh.first_shelf_time), s.stat_date)) AS first_date
        FROM compass_sku_sales s
        LEFT JOIN compass_msn_shelf sh ON sh.msn = s.msn
        WHERE s.osn IN
        <foreach collection="osns" item="osn" open="(" separator="," close=")">#{osn}</foreach>
        GROUP BY s.osn
        </script>
        """
    )
    fun selectFirstDatesByOsns(@Param("osns") osns: List<String>): List<CodeFirstDateRow>

    /** 货号首次上架日期：优先取罗盘导出的首次上架时间，缺失时回退最早统计日期 */
    @Select(
        """
        <script>
        SELECT s.msn AS code,
               MIN(COALESCE(DATE(sh.first_shelf_time), s.stat_date)) AS first_date
        FROM compass_sku_sales s
        LEFT JOIN compass_msn_shelf sh ON sh.msn = s.msn
        WHERE s.msn IN
        <foreach collection="msns" item="msn" open="(" separator="," close=")">#{msn}</foreach>
        GROUP BY s.msn
        </script>
        """
    )
    fun selectFirstDatesByMsns(@Param("msns") msns: List<String>): List<CodeFirstDateRow>

    /**
     * 按货号聚合批次所选款式在监控区间内的罗盘数据（货号列表模式）。
     * 从批次已选款号驱动，走 (osn, stat_date, msn) 覆盖索引只扫相关货号与区间，
     * 避免 FORCE INDEX(idx_date) 全区间扫描；行唯一键是 (stat_date, product_id)，
     * 同一货号同日可能有多个商品，活跃天数必须按日期去重。
     */
    @Select(
        """
        SELECT c.msn AS msn,
               COALESCE(MAX(NULLIF(c.osn, '')), '') AS osn,
               COALESCE(MAX(NULLIF(c.product_name, '')), '') AS style_name,
               MAX(c.image_url) AS image_url,
               MAX(c.category_id) AS category_id,
               COALESCE(MAX(NULLIF(c.category_name, '')), '未分类') AS category_name,
               COUNT(DISTINCT c.stat_date) AS active_days,
               COALESCE(SUM(c.exposure_uv), 0) AS exposure_uv,
               COALESCE(SUM(c.detail_uv), 0) AS detail_uv,
               COALESCE(SUM(c.favorite_count), 0) AS favorite_count,
               COALESCE(SUM(c.cart_uv), 0) AS cart_uv,
               COALESCE(SUM(c.sales_qty), 0) AS sales_qty,
               COALESCE(SUM(c.sales_amount), 0) AS sales_amount
        FROM (
          SELECT DISTINCT osn
          FROM compass_monitor_batch_style
          WHERE batch_id = #{batchId}
        ) sel
        JOIN compass_sku_sales c ON c.osn = sel.osn
        WHERE c.stat_date >= #{startDate} AND c.stat_date <= #{endDate}
          AND c.msn IS NOT NULL AND c.msn <> ''
        GROUP BY c.msn
        """
    )
    fun selectMsnAggregates(
        @Param("batchId") batchId: Long,
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate
    ): List<MonitorMsnAggregateRow>

    /** 选款弹窗的分类下拉 */
    @Select(
        """
        SELECT DISTINCT category_name
        FROM compass_sku_sales
        WHERE category_name IS NOT NULL AND category_name <> ''
        ORDER BY category_name
        """
    )
    fun selectOptionCategories(): List<String>

    @Select(
        """
        SELECT COUNT(*) AS style_count,
               COALESCE(SUM(msn_count), 0) AS msn_count,
               COALESCE(SUM(exposure_uv), 0) AS exposure_uv,
               COALESCE(SUM(detail_uv), 0) AS detail_uv,
               COALESCE(SUM(fav_cart_count), 0) AS fav_cart_count,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount
        FROM compass_monitor_style
        WHERE batch_id = #{batchId}
        """
    )
    fun selectSummary(@Param("batchId") batchId: Long): MonitorStyleSummaryView?

    @Select(
        """
        SELECT DISTINCT category_name
        FROM compass_monitor_style
        WHERE batch_id = #{batchId} AND category_name IS NOT NULL AND category_name <> ''
        ORDER BY category_name
        """
    )
    fun selectCategories(@Param("batchId") batchId: Long): List<String>

    /**
     * 批次快照批量写入（每批 500 行以内）。
     */
    @Insert(
        """
        <script>
        INSERT INTO compass_monitor_style
          (batch_id, osn, style_name, image_url, category_id, category_name, msn_count, active_days,
           exposure_uv, detail_uv, favorite_count, cart_uv, fav_cart_count, sales_qty, sales_amount,
           click_rate, daily_sales, exposure_ratio, fav_cart_ratio, auto_tags)
        VALUES
        <foreach collection="list" item="r" separator=",">
          (#{r.batchId},#{r.osn},#{r.styleName},#{r.imageUrl},#{r.categoryId},#{r.categoryName},#{r.msnCount},#{r.activeDays},
           #{r.exposureUv},#{r.detailUv},#{r.favoriteCount},#{r.cartUv},#{r.favCartCount},#{r.salesQty},#{r.salesAmount},
           #{r.clickRate},#{r.dailySales},#{r.exposureRatio},#{r.favCartRatio},#{r.autoTags})
        </foreach>
        </script>
        """
    )
    fun batchInsert(@Param("list") list: List<CompassMonitorStyleEntity>): Int
}
