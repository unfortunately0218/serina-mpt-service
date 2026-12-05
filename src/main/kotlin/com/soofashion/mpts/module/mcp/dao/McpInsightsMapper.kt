package com.soofashion.mpts.module.mcp.dao

import com.soofashion.mpts.module.compass.dto.WarehousePrefixRule
import com.soofashion.mpts.module.mcp.dto.McpAikucunCategoryRow
import com.soofashion.mpts.module.mcp.dto.McpCategoryDailyRow
import com.soofashion.mpts.module.mcp.dto.McpDateRangeRow
import com.soofashion.mpts.module.mcp.dto.McpMonthlyWarehouseRow
import com.soofashion.mpts.module.mcp.dto.McpMsnSalesRow
import com.soofashion.mpts.module.mcp.dto.McpRejectDailyRow
import com.soofashion.mpts.module.mcp.dto.McpRejectMsnRow
import com.soofashion.mpts.module.mcp.dto.McpShelfRow
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * MCP 洞察类只读查询。
 *
 * 只补充现有分析服务没有直接暴露的口径：罗盘首上架时间窗口、指定品类（可跨多个三级类目）的
 * 日趋势、货号区间销售叠加、爱库存平台类目清单。
 * 仓库过滤与 CompassAnalysisMapper 保持一致：按货号前缀最长匹配，未匹配归入「未配置」。
 */
@Mapper
interface McpInsightsMapper {

    @Select(
        """
        SELECT DATE(MIN(first_shelf_time)) AS earliest,
               DATE(MAX(first_shelf_time)) AS latest,
               COUNT(*) AS total
        FROM compass_msn_shelf
        """
    )
    fun selectShelfRange(): McpDateRangeRow

    /** 区间内首次上架的货号（罗盘导出字段），联货号汇总取款号/商品信息 */
    @Select(
        """
        <script>
        SELECT sh.msn AS msn,
               sh.first_shelf_time AS first_shelf_time,
               c.osn AS osn,
               c.product_name AS product_name,
               c.image_url AS image_url,
               c.category_name AS category_name
        FROM compass_msn_shelf sh
        LEFT JOIN compass_msn_summary c ON c.msn = sh.msn
        WHERE sh.first_shelf_time >= #{startTime}
          AND sh.first_shelf_time &lt; #{endTime}
        <if test="warehouses != null and warehouses.size() > 0">
          AND (
            CASE
            <foreach collection="rules" item="rule">
              WHEN sh.msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
            </foreach>
            ELSE '未配置'
            END
          ) IN
          <foreach collection="warehouses" item="w" open="(" separator="," close=")">#{w}</foreach>
        </if>
        ORDER BY sh.first_shelf_time DESC
        LIMIT #{limit}
        </script>
        """
    )
    fun selectShelfRows(
        @Param("startTime") startTime: LocalDateTime,
        @Param("endTime") endTime: LocalDateTime,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>,
        @Param("limit") limit: Int
    ): List<McpShelfRow>

    /** 指定货号在区间内的销售汇总（新品叠加近 N 天表现） */
    @Select(
        """
        <script>
        SELECT msn AS msn,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount,
               COUNT(DISTINCT CASE WHEN sales_qty > 0 THEN stat_date END) AS active_days
        FROM compass_sku_sales
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
          AND msn IN
          <foreach collection="msns" item="msn" open="(" separator="," close=")">#{msn}</foreach>
        GROUP BY msn
        </script>
        """
    )
    fun selectMsnSales(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("msns") msns: List<String>
    ): List<McpMsnSalesRow>

    /**
     * 指定三级品类（可多个）按日汇总。
     * categories 为空即不限定品类，用于「全部品类」趋势。
     */
    @Select(
        """
        <script>
        SELECT stat_date AS stat_date,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount,
               COALESCE(SUM(exposure_uv), 0) AS exposure_uv,
               COALESCE(SUM(detail_uv), 0) AS detail_uv,
               COALESCE(SUM(customer_count), 0) AS customer_count
        FROM compass_sku_sales
        <if test="useDateIndex">FORCE INDEX(idx_date)</if>
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
          AND msn IS NOT NULL AND msn != ''
        <if test="categories != null and categories.size() > 0">
          AND COALESCE(NULLIF(TRIM(category_name), ''), '未分类') IN
          <foreach collection="categories" item="c" open="(" separator="," close=")">#{c}</foreach>
        </if>
        <if test="warehouses != null and warehouses.size() > 0">
          AND (
            CASE
            <foreach collection="rules" item="rule">
              WHEN msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
            </foreach>
            ELSE '未配置'
            END
          ) IN
          <foreach collection="warehouses" item="w" open="(" separator="," close=")">#{w}</foreach>
        </if>
        GROUP BY stat_date
        ORDER BY stat_date
        </script>
        """
    )
    fun selectCategoryDailyRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("useDateIndex") useDateIndex: Boolean,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>,
        @Param("categories") categories: List<String>?
    ): List<McpCategoryDailyRow>

    /** 仓库 × 月份销售与拒退汇总（跨月任意区间，按货号前缀归仓） */
    @Select(
        """
        <script>
        SELECT DATE_FORMAT(stat_date, '%Y-%m') AS month,
               (
                 CASE
                 <foreach collection="rules" item="rule">
                   WHEN msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
                 </foreach>
                 ELSE '未配置'
                 END
               ) AS warehouse,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount,
               COALESCE(SUM(reject_qty), 0) AS reject_qty,
               COALESCE(SUM(reject_amount), 0) AS reject_amount
        FROM compass_sku_sales
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
          AND msn IS NOT NULL AND msn != ''
        <if test="categories != null and categories.size() > 0">
          AND COALESCE(NULLIF(TRIM(category_name), ''), '未分类') IN
          <foreach collection="categories" item="c" open="(" separator="," close=")">#{c}</foreach>
        </if>
        <if test="warehouses != null and warehouses.size() > 0">
          AND (
            CASE
            <foreach collection="rules" item="rule">
              WHEN msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
            </foreach>
            ELSE '未配置'
            END
          ) IN
          <foreach collection="warehouses" item="w" open="(" separator="," close=")">#{w}</foreach>
        </if>
        GROUP BY month, warehouse
        ORDER BY month, warehouse
        </script>
        """
    )
    fun selectMonthlyWarehouseRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>,
        @Param("categories") categories: List<String>?
    ): List<McpMonthlyWarehouseRow>

    /**
     * 拒退分析一次扫描：按日期 × 仓库汇总销售与拒退。
     * 汇总、趋势、分仓三项由应用层从同一份结果聚合，避免对两百万行明细重复扫表。
     */
    @Select(
        """
        <script>
        SELECT stat_date AS stat_date,
               (
                 CASE
                 <foreach collection="rules" item="rule">
                   WHEN msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
                 </foreach>
                 ELSE '未配置'
                 END
               ) AS warehouse,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount,
               COALESCE(SUM(reject_qty), 0) AS reject_qty,
               COALESCE(SUM(reject_amount), 0) AS reject_amount
        FROM compass_sku_sales
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
          AND msn IS NOT NULL AND msn != ''
        <if test="warehouses != null and warehouses.size() > 0">
          AND (
            CASE
            <foreach collection="rules" item="rule">
              WHEN msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
            </foreach>
            ELSE '未配置'
            END
          ) IN
          <foreach collection="warehouses" item="w" open="(" separator="," close=")">#{w}</foreach>
        </if>
        GROUP BY stat_date, warehouse
        ORDER BY stat_date
        </script>
        """
    )
    fun selectDailyWarehouseRejectRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>
    ): List<McpRejectDailyRow>

    /** 拒退 TOP 货号：只聚合有拒退的行，避免为全量货号计算销量 */
    @Select(
        """
        <script>
        SELECT msn AS msn,
               COALESCE(SUM(reject_qty), 0) AS reject_qty,
               COALESCE(SUM(reject_amount), 0) AS reject_amount
        FROM compass_sku_sales
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
          AND reject_qty > 0
          AND msn IS NOT NULL AND msn != ''
        <if test="warehouses != null and warehouses.size() > 0">
          AND (
            CASE
            <foreach collection="rules" item="rule">
              WHEN msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
            </foreach>
            ELSE '未配置'
            END
          ) IN
          <foreach collection="warehouses" item="w" open="(" separator="," close=")">#{w}</foreach>
        </if>
        GROUP BY msn
        ORDER BY SUM(reject_amount) DESC, SUM(reject_qty) DESC
        LIMIT #{limit}
        </script>
        """
    )
    fun selectRejectMsnRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>,
        @Param("limit") limit: Int
    ): List<McpRejectMsnRow>

    /** 唯品会三级类目清单：读货号汇总表，避免对两百万行明细做 DISTINCT */
    @Select(
        """
        SELECT DISTINCT COALESCE(NULLIF(TRIM(category_name), ''), '未分类') AS category_name
        FROM compass_msn_summary
        ORDER BY category_name
        """
    )
    fun selectSummaryCategories(): List<String>

    /** 爱库存平台商品类目清单（平台三级类目） */
    @Select(
        """
        SELECT first_category_name AS first_category_name,
               second_category_name AS second_category_name,
               category_name AS category_name,
               COUNT(*) AS product_count
        FROM aikucun_product
        WHERE category_name IS NOT NULL
          AND TRIM(category_name) != ''
        GROUP BY first_category_name, second_category_name, category_name
        ORDER BY product_count DESC
        LIMIT 2000
        """
    )
    fun selectAikucunCategoryRows(): List<McpAikucunCategoryRow>
}
