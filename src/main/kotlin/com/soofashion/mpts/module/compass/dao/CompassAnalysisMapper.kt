package com.soofashion.mpts.module.compass.dao

import com.soofashion.mpts.module.compass.dto.CompassAnalysisCategoryOnlineRow
import com.soofashion.mpts.module.compass.dto.CompassAnalysisCategoryRow
import com.soofashion.mpts.module.compass.dto.CompassCategoryDailyTotal
import com.soofashion.mpts.module.compass.dto.CompassCategoryTrendRow
import com.soofashion.mpts.module.compass.dto.CompassAnalysisDailyRow
import com.soofashion.mpts.module.compass.dto.CompassAnalysisPriceBandRow
import com.soofashion.mpts.module.compass.dto.CompassAnalysisTotalsRow
import com.soofashion.mpts.module.compass.dto.CompassOsnMetaRow
import com.soofashion.mpts.module.compass.dto.CompassNewProductRow
import com.soofashion.mpts.module.compass.dto.CompassOnlineMsnRow
import com.soofashion.mpts.module.compass.dto.CompassMsnDailyRow
import com.soofashion.mpts.module.compass.dto.CompassProductActiveDaysRow
import com.soofashion.mpts.module.compass.dto.CompassProductAggRow
import com.soofashion.mpts.module.compass.dto.CompassProductAnalysisRow
import com.soofashion.mpts.module.compass.dto.CompassProductDailyRow
import com.soofashion.mpts.module.compass.dto.CompassProductMetaRow
import com.soofashion.mpts.module.compass.dto.CompassProductOsnSourceRow
import com.soofashion.mpts.module.compass.dto.CompassRejectDailyRow
import com.soofashion.mpts.module.compass.dto.CompassRejectMsnRow
import com.soofashion.mpts.module.compass.dto.CompassRejectTotalsRow
import com.soofashion.mpts.module.compass.dto.CompassRejectWarehouseRow
import com.soofashion.mpts.module.compass.dto.CompassStylePriceRow
import com.soofashion.mpts.module.compass.dto.CompassSupplierUnsetMsnRow
import com.soofashion.mpts.module.compass.dto.CompassWarehouseDailyRow
import com.soofashion.mpts.module.compass.dto.CompassWarehouseOnlineDailyRow
import com.soofashion.mpts.module.compass.dto.CompassWarehouseRejectDailyRow
import com.soofashion.mpts.module.compass.dto.WarehousePrefixRule
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import java.time.LocalDate

/**
 * 罗盘数据分析聚合查询。
 * 数据源均为 compass_sku_sales（粒度 stat_date + msn），按区间做只读聚合。
 */
@Mapper
interface CompassAnalysisMapper {

    @Select("SELECT MAX(stat_date) FROM compass_sku_sales")
    fun selectMaxStatDate(): LocalDate?

    @Select("SELECT MIN(stat_date) FROM compass_sku_sales")
    fun selectMinStatDate(): LocalDate?

    /** 区间汇总指标 */
    @Select(
        """
        <script>
        SELECT COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount,
               COALESCE(SUM(exposure_uv), 0) AS exposure_uv,
               COALESCE(SUM(detail_uv), 0) AS detail_uv,
               COALESCE(SUM(favorite_count), 0) AS favorite_count,
               COALESCE(SUM(cart_uv), 0) AS cart_uv,
               COALESCE(SUM(customer_count), 0) AS customer_count,
               COALESCE(SUM(brand_new_customer_count), 0) AS brand_new_customer_count,
               COUNT(DISTINCT CASE WHEN sales_qty > 0 THEN osn END) AS active_styles,
               COUNT(DISTINCT CASE WHEN sales_qty > 0 THEN msn END) AS active_msns
        FROM compass_sku_sales
        <if test="useDateIndex">FORCE INDEX(idx_date)</if>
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
        </script>
        """
    )
    fun selectTotals(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("useDateIndex") useDateIndex: Boolean,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>
    ): CompassAnalysisTotalsRow

    /** 区间按日汇总 */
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
    fun selectDailyRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("useDateIndex") useDateIndex: Boolean,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>
    ): List<CompassAnalysisDailyRow>

    /** 各仓销售时间轴（汇总表未就绪时的明细回退）：按日 × 仓库汇总销售与流量 */
    @Select(
        """
        <script>
        SELECT stat_date AS stat_date,
               CASE
               <foreach collection="rules" item="rule">
                 WHEN msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
               </foreach>
               ELSE '未配置'
               END AS warehouse,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount,
               COALESCE(SUM(exposure_uv), 0) AS exposure_uv,
               COALESCE(SUM(detail_uv), 0) AS detail_uv,
               COALESCE(SUM(cart_uv), 0) AS cart_uv,
               COALESCE(SUM(customer_count), 0) AS customer_count
        FROM compass_sku_sales
        <if test="useDateIndex">FORCE INDEX(idx_date)</if>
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
    fun selectWarehouseDailyRawRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("useDateIndex") useDateIndex: Boolean,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>
    ): List<CompassWarehouseDailyRow>

    /** 各仓销售时间轴：按日 × 仓库汇总拒退数量 */
    @Select(
        """
        <script>
        SELECT stat_date AS stat_date,
               CASE
               <foreach collection="rules" item="rule">
                 WHEN msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
               </foreach>
               ELSE '未配置'
               END AS warehouse,
               COALESCE(SUM(reject_qty), 0) AS reject_qty
        FROM compass_sku_sales
        <if test="useDateIndex">FORCE INDEX(idx_date)</if>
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
    fun selectWarehouseRejectDailyRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("useDateIndex") useDateIndex: Boolean,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>
    ): List<CompassWarehouseRejectDailyRow>

    /**
     * 各仓销售时间轴：按日 × 仓库统计「上架」快照的在线货号/款号去重数。
     * 在线状态逐日快照，无法从预聚合表得到，走明细 idx_date 扫描。
     */
    @Select(
        """
        <script>
        SELECT t.stat_date AS stat_date,
               t.wh AS warehouse,
               COUNT(DISTINCT t.msn) AS online_msns,
               COUNT(DISTINCT t.osn) AS online_styles
        FROM (
          SELECT stat_date,
                 CASE
                 <foreach collection="rules" item="rule">
                   WHEN msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
                 </foreach>
                 ELSE '未配置'
                 END AS wh,
                 msn, osn
          FROM compass_sku_sales
          <if test="useDateIndex">FORCE INDEX(idx_date)</if>
          WHERE stat_date BETWEEN #{startDate} AND #{endDate}
            AND product_status = '上架'
            AND msn IS NOT NULL AND msn != ''
            AND osn IS NOT NULL AND osn != ''
        ) t
        <if test="warehouses != null and warehouses.size() > 0">
          WHERE t.wh IN
          <foreach collection="warehouses" item="w" open="(" separator="," close=")">#{w}</foreach>
        </if>
        GROUP BY t.stat_date, t.wh
        ORDER BY t.stat_date
        </script>
        """
    )
    fun selectWarehouseOnlineDailyRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("useDateIndex") useDateIndex: Boolean,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>
    ): List<CompassWarehouseOnlineDailyRow>

    /** 区间按三级分类汇总 */
    @Select(
        """
        <script>
        SELECT COALESCE(NULLIF(TRIM(category_name), ''), '未分类') AS name,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount,
               COALESCE(SUM(exposure_uv), 0) AS exposure_uv,
               COALESCE(SUM(detail_uv), 0) AS detail_uv,
               COALESCE(SUM(favorite_count), 0) AS favorite_count,
               COALESCE(SUM(cart_uv), 0) AS cart_uv,
               COALESCE(SUM(customer_count), 0) AS customer_count,
               COUNT(DISTINCT CASE WHEN sales_qty > 0 THEN osn END) AS active_styles,
               COUNT(DISTINCT CASE WHEN sales_qty > 0 THEN msn END) AS active_msns
        FROM compass_sku_sales
        <if test="useDateIndex">FORCE INDEX(idx_date)</if>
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
        GROUP BY name
        ORDER BY SUM(sales_amount) DESC
        </script>
        """
    )
    fun selectCategoryRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("useDateIndex") useDateIndex: Boolean,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>
    ): List<CompassAnalysisCategoryRow>

    /**
     * 区间按供应商汇总：罗盘明细 LEFT JOIN 商品资料供应商，
     * 未维护供应商的货号归入「未设置供应商」。
     */
    @Select(
        """
        <script>
        SELECT COALESCE(NULLIF(TRIM(p.supplier), ''), '未设置供应商') AS name,
               COALESCE(SUM(s.sales_qty), 0) AS sales_qty,
               COALESCE(SUM(s.sales_amount), 0) AS sales_amount,
               COALESCE(SUM(s.exposure_uv), 0) AS exposure_uv,
               COALESCE(SUM(s.detail_uv), 0) AS detail_uv,
               COALESCE(SUM(s.favorite_count), 0) AS favorite_count,
               COALESCE(SUM(s.cart_uv), 0) AS cart_uv,
               COALESCE(SUM(s.customer_count), 0) AS customer_count,
               COUNT(DISTINCT CASE WHEN s.sales_qty > 0 THEN s.osn END) AS active_styles,
               COUNT(DISTINCT CASE WHEN s.sales_qty > 0 THEN s.msn END) AS active_msns
        FROM compass_sku_sales s
        <if test="useDateIndex">FORCE INDEX(idx_date)</if>
        LEFT JOIN (
          <!-- 供应商维护在款号（product.supplier）上，经 product_sku 展开到货号；product.msn 兜底 -->
          SELECT msn, MAX(supplier) AS supplier
          FROM (
            SELECT k.msn AS msn, NULLIF(TRIM(p.supplier), '') AS supplier
            FROM product_sku k
            JOIN product p ON CONVERT(p.osn USING utf8mb4) = CONVERT(k.osn USING utf8mb4)
            WHERE k.msn IS NOT NULL AND k.msn != ''
            UNION ALL
            SELECT p.msn AS msn, NULLIF(TRIM(p.supplier), '') AS supplier
            FROM product p
            WHERE p.msn IS NOT NULL AND p.msn != ''
          ) x
          GROUP BY msn
        <!-- product 与 compass_sku_sales 建表排序规则不同（general_ci / 0900_ai_ci），统一转换后再比较 -->
        ) p ON CONVERT(p.msn USING utf8mb4) = CONVERT(s.msn USING utf8mb4)
        WHERE s.stat_date BETWEEN #{startDate} AND #{endDate}
          AND s.msn IS NOT NULL AND s.msn != ''
        <if test="warehouses != null and warehouses.size() > 0">
          AND (
            CASE
            <foreach collection="rules" item="rule">
              WHEN s.msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
            </foreach>
            ELSE '未配置'
            END
          ) IN
          <foreach collection="warehouses" item="w" open="(" separator="," close=")">#{w}</foreach>
        </if>
        GROUP BY name
        ORDER BY SUM(s.sales_amount) DESC
        </script>
        """
    )
    fun selectSupplierRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("useDateIndex") useDateIndex: Boolean,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>
    ): List<CompassAnalysisCategoryRow>

    /** 「未设置供应商」货号明细（明细表口径）：商品资料未维护供应商的货号 */
    @Select(
        """
        <script>
        SELECT s.msn AS msn,
               COALESCE(MAX(s.osn), '') AS osn,
               COALESCE(MAX(s.product_name), '') AS product_name,
               COALESCE(MAX(NULLIF(TRIM(s.category_name), '')), '未分类') AS category_name,
               COALESCE(SUM(s.sales_qty), 0) AS sales_qty,
               COALESCE(SUM(s.sales_amount), 0) AS sales_amount,
               COALESCE(SUM(s.exposure_uv), 0) AS exposure_uv,
               COALESCE(SUM(s.detail_uv), 0) AS detail_uv,
               COALESCE(SUM(s.customer_count), 0) AS customer_count
        FROM compass_sku_sales s
        <if test="useDateIndex">FORCE INDEX(idx_date)</if>
        LEFT JOIN (
          SELECT msn, MAX(supplier) AS supplier
          FROM (
            SELECT k.msn AS msn, NULLIF(TRIM(p.supplier), '') AS supplier
            FROM product_sku k
            JOIN product p ON CONVERT(p.osn USING utf8mb4) = CONVERT(k.osn USING utf8mb4)
            WHERE k.msn IS NOT NULL AND k.msn != ''
            UNION ALL
            SELECT p.msn AS msn, NULLIF(TRIM(p.supplier), '') AS supplier
            FROM product p
            WHERE p.msn IS NOT NULL AND p.msn != ''
          ) x
          GROUP BY msn
        ) p ON CONVERT(p.msn USING utf8mb4) = CONVERT(s.msn USING utf8mb4)
        WHERE s.stat_date BETWEEN #{startDate} AND #{endDate}
          AND s.msn IS NOT NULL AND s.msn != ''
          AND p.supplier IS NULL
        <if test="warehouses != null and warehouses.size() > 0">
          AND (
            CASE
            <foreach collection="rules" item="rule">
              WHEN s.msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
            </foreach>
            ELSE '未配置'
            END
          ) IN
          <foreach collection="warehouses" item="w" open="(" separator="," close=")">#{w}</foreach>
        </if>
        GROUP BY s.msn
        ORDER BY SUM(s.sales_amount) DESC
        </script>
        """
    )
    fun selectUnsetSupplierMsnRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("useDateIndex") useDateIndex: Boolean,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>
    ): List<CompassSupplierUnsetMsnRow>

    /** 单个三级分类的按日销售趋势（明细表口径） */
    @Select(
        """
        <script>
        SELECT stat_date AS statDate,
               COALESCE(SUM(sales_amount), 0) AS salesAmount,
               COALESCE(SUM(sales_qty), 0) AS salesQty
        FROM compass_sku_sales
        <if test="useDateIndex">FORCE INDEX(idx_date)</if>
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
          AND msn IS NOT NULL AND msn != ''
          AND COALESCE(NULLIF(TRIM(category_name), ''), '未分类') = #{categoryName}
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
        @Param("categoryName") categoryName: String
    ): List<CompassCategoryTrendRow>

    /** 单个三级分类趋势的按日全部品类合计（用于计算占总计百分比） */
    @Select(
        """
        <script>
        SELECT stat_date AS statDate,
               COALESCE(SUM(sales_amount), 0) AS salesAmount,
               COALESCE(SUM(sales_qty), 0) AS salesQty
        FROM compass_sku_sales
        <if test="useDateIndex">FORCE INDEX(idx_date)</if>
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
        GROUP BY stat_date
        ORDER BY stat_date
        </script>
        """
    )
    fun selectCategoryDailyTotals(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("useDateIndex") useDateIndex: Boolean,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>
    ): List<CompassCategoryDailyTotal>

    /**
     * 区间按三级分类统计在架（product_status='上架'）货号去重数。
     * 附带 WITH ROLLUP 合计行（total_row=1），其 online_msns 为全分类去重总数，
     * 供品类分析页计算动销率 = 动销货号 / 在线货号。逐行去重扫描较重，仅品类页使用。
     */
    @Select(
        """
        <script>
        SELECT COALESCE(NULLIF(TRIM(category_name), ''), '未分类') AS name,
               COUNT(DISTINCT msn) AS online_msns,
               GROUPING(COALESCE(NULLIF(TRIM(category_name), ''), '未分类')) AS total_row
        FROM compass_sku_sales
        <if test="useDateIndex">FORCE INDEX(idx_date)</if>
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
          AND product_status = '上架'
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
        GROUP BY name WITH ROLLUP
        </script>
        """
    )
    fun selectCategoryOnlineRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("useDateIndex") useDateIndex: Boolean,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>
    ): List<CompassAnalysisCategoryOnlineRow>

    /** 区间按行件单价分档汇总 */
    @Select(
        """
        <script>
        SELECT CASE
                 WHEN sales_amount / sales_qty &lt; 100 THEN '0-99'
                 WHEN sales_amount / sales_qty &lt; 200 THEN '100-199'
                 WHEN sales_amount / sales_qty &lt; 300 THEN '200-299'
                 WHEN sales_amount / sales_qty &lt; 500 THEN '300-499'
                 WHEN sales_amount / sales_qty &lt; 800 THEN '500-799'
                 WHEN sales_amount / sales_qty &lt; 1000 THEN '800-999'
                 ELSE '1000+'
               END AS name,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount
        FROM compass_sku_sales
        <if test="useDateIndex">FORCE INDEX(idx_date)</if>
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
          AND sales_qty > 0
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
        GROUP BY name
        </script>
        """
    )
    fun selectPriceBandRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("useDateIndex") useDateIndex: Boolean,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>
    ): List<CompassAnalysisPriceBandRow>

    /**
     * 新品货号：首次出现在罗盘数据的历史不早于 cohortStart，且首条记录落在 cohort 区间内。
     * 动销指标取 activity 区间（上新当月/次月模式可与 cohort 不同）。
     * 用 idx_msn_stat 的分组跳跃扫描求每个货号首日，再回取首日行与动销指标，
     * 避免全历史 NOT EXISTS 物化扫描。
     */
    @Select(
        """
        <script>
        SELECT c.msn AS msn,
               c.first_date AS first_date,
               s.osn AS osn,
               s.product_name AS product_name,
               s.image_url AS image_url,
               s.category_name AS category_name,
               COALESCE(SUM(a.sales_qty), 0) AS sales_qty,
               COALESCE(SUM(a.sales_amount), 0) AS sales_amount,
               COALESCE(SUM(a.exposure_uv), 0) AS exposure_uv,
               COALESCE(SUM(a.detail_uv), 0) AS detail_uv,
               COALESCE(SUM(a.customer_count), 0) AS customer_count
        FROM (
          SELECT a0.msn AS msn,
                 MIN(a0.stat_date) AS min_date,
                 COALESCE(DATE(sh0.first_shelf_time), MIN(a0.stat_date)) AS first_date
          FROM compass_sku_sales a0
          LEFT JOIN compass_msn_shelf sh0 ON sh0.msn = a0.msn
          WHERE a0.msn IS NOT NULL AND a0.msn != ''
          GROUP BY a0.msn
          HAVING first_date BETWEEN #{cohortStart} AND #{cohortEnd}
        ) c
        JOIN compass_sku_sales s
          ON s.msn = c.msn
          AND s.stat_date = c.min_date
        LEFT JOIN compass_sku_sales a
          ON a.msn = c.msn
          AND a.stat_date BETWEEN #{activityStart} AND #{activityEnd}
        <if test="warehouses != null and warehouses.size() > 0">
        WHERE (
          CASE
          <foreach collection="rules" item="rule">
            WHEN c.msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
          </foreach>
          ELSE '未配置'
          END
        ) IN
        <foreach collection="warehouses" item="w" open="(" separator="," close=")">#{w}</foreach>
        </if>
        GROUP BY c.msn, c.first_date, s.osn, s.product_name, s.image_url, s.category_name
        ORDER BY COALESCE(SUM(a.sales_amount), 0) DESC, c.first_date DESC
        </script>
        """
    )
    fun selectNewProductCohortRows(
        @Param("cohortStart") cohortStart: LocalDate,
        @Param("cohortEnd") cohortEnd: LocalDate,
        @Param("activityStart") activityStart: LocalDate,
        @Param("activityEnd") activityEnd: LocalDate,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>
    ): List<CompassNewProductRow>

    /**
     * 指定日期的在线货号快照：取商品状态为「上架」的货号明细（仓库 + 货号 + 款号 + 分类 + 当日销量）。
     * 行唯一键是 (stat_date, product_id)，同一货号同日可能有多个商品，故按货号去重后
     * 每个货号仅一行，结果即货号维度明细，由调用方按仓库/品类/价格段聚合。
     * 当日销量为该货号同日多个商品销量之和，用于判定当日是否动销。
     */
    @Select(
        """
        <script>
        SELECT w.wh AS warehouse_name,
               w.msn AS msn,
               w.osn AS osn,
               w.category_name AS category_name,
               w.sales_qty AS sales_qty
        FROM (
          SELECT CASE
          <foreach collection="rules" item="rule">
            WHEN msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
          </foreach>
          ELSE '未配置'
          END AS wh,
          msn,
          MAX(osn) AS osn,
          MAX(category_name) AS category_name,
          SUM(sales_qty) AS sales_qty
          FROM compass_sku_sales
          WHERE stat_date = #{statDate}
            AND product_status = '上架'
            AND msn IS NOT NULL AND msn != ''
            AND osn IS NOT NULL AND osn != ''
          GROUP BY wh, msn
        ) w
        <if test="warehouses != null and warehouses.size() > 0">
          WHERE w.wh IN
          <foreach collection="warehouses" item="warehouse" open="(" separator="," close=")">#{warehouse}</foreach>
        </if>
        ORDER BY w.wh, w.osn, w.msn
        </script>
        """
    )
    fun selectOnlineMsnRows(
        @Param("statDate") statDate: LocalDate,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>
    ): List<CompassOnlineMsnRow>

    /**
     * 货号最近成交价：仅对所选日期当天「上架」的货号，取最近一个有销量的统计日，
     * 按当日销售额/销量计算成交均价。以当天货号为驱动半连接，走 (msn, stat_date) 覆盖索引，
     * 避免对全量历史做窗口排序。无成交记录的货号由调用方归入「无成交价」。
     */
    @Select(
        """
        <script>
        SELECT h.msn AS msn,
               h.sales_amount / NULLIF(h.sales_qty, 0) AS price
        FROM (
          SELECT s.msn AS msn,
                 MAX(h.stat_date) AS last_date
          FROM (
            SELECT msn
            FROM compass_sku_sales
            WHERE stat_date = #{statDate}
              AND product_status = '上架'
              AND msn IS NOT NULL AND msn != ''
              AND osn IS NOT NULL AND osn != ''
          ) s
          JOIN compass_sku_sales h ON h.msn = s.msn
          WHERE h.stat_date &lt;= #{statDate}
            AND h.sales_qty &gt; 0
          GROUP BY s.msn
        ) p
        JOIN compass_sku_sales h
          ON h.msn = p.msn
          AND h.stat_date = p.last_date
        </script>
        """
    )
    fun selectLatestMsnPrices(
        @Param("statDate") statDate: LocalDate
    ): List<CompassStylePriceRow>

    /**
     * 当月新品货号：以所选日期当天「上架」的货号为基准，且当月之前（stat_date &lt; monthStart）
     * 无任何记录（即首次出现在当月）。用 NOT EXISTS 走 (msn, stat_date) 覆盖索引，避免全表分组。
     * 仓库过滤由在线明细保证，故此处不按仓库收窄。
     */
    @Select(
        """
        <script>
        SELECT s.msn
        FROM (
          SELECT msn
          FROM compass_sku_sales
          WHERE stat_date = #{statDate}
            AND product_status = '上架'
            AND msn IS NOT NULL AND msn != ''
            AND osn IS NOT NULL AND osn != ''
        ) s
        WHERE NOT EXISTS (
          SELECT 1
          FROM compass_sku_sales h
          WHERE h.msn = s.msn
            AND h.stat_date &lt; #{monthStart}
        )
        </script>
        """
    )
    fun selectMonthNewMsns(
        @Param("monthStart") monthStart: LocalDate,
        @Param("statDate") statDate: LocalDate
    ): List<String>

    /** 单品分析：区间内按货号聚合的总数（与明细查询同一过滤条件） */
    @Select(
        """
        <script>
        SELECT COUNT(*)
        FROM (
          SELECT msn
          FROM compass_sku_sales
          <if test="useDateIndex">FORCE INDEX(idx_date)</if>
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
          <if test="categories != null and categories.size() > 0">
            AND COALESCE(NULLIF(TRIM(category_name), ''), '未分类') IN
            <foreach collection="categories" item="c" open="(" separator="," close=")">#{c}</foreach>
          </if>
          <if test="keyword != null and keyword != ''">
            AND (
              msn LIKE CONCAT('%', #{keyword}, '%')
              OR osn LIKE CONCAT('%', #{keyword}, '%')
              OR product_name LIKE CONCAT('%', #{keyword}, '%')
            )
          </if>
          <if test="msns != null and msns.size() > 0">
            AND msn IN
            <foreach collection="msns" item="o" open="(" separator="," close=")">#{o}</foreach>
          </if>
          <if test="osns != null and osns.size() > 0">
            AND osn IN
            <foreach collection="osns" item="m" open="(" separator="," close=")">#{m}</foreach>
          </if>
          GROUP BY msn
        ) t
        </script>
        """
    )
    fun countProductRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("useDateIndex") useDateIndex: Boolean,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>,
        @Param("categories") categories: List<String>?,
        @Param("keyword") keyword: String?,
        @Param("msns") msns: List<String>?,
        @Param("osns") osns: List<String>?
    ): Long

    /**
     * 单品分析：区间内按货号聚合销售额、销量与流量指标，支持服务端排序 + 分页。
     * 商品名/图片取区间内聚合值；仓库由款号前缀规则推导。
     */
    @Select(
        """
        <script>
        SELECT msn AS msn,
               MAX(osn) AS osn,
               MAX(product_name) AS product_name,
               MAX(image_url) AS image_url,
               MAX(product_link) AS product_url,
               MAX(COALESCE(NULLIF(TRIM(category_name), ''), '未分类')) AS category_name,
               MAX(
                 CASE
                 <foreach collection="rules" item="rule">
                   WHEN msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
                 </foreach>
                 ELSE '未配置'
                 END
               ) AS warehouse,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount,
               COALESCE(SUM(exposure_uv), 0) AS exposure_uv,
               COALESCE(SUM(detail_uv), 0) AS detail_uv,
               COALESCE(SUM(favorite_count), 0) AS favorite_count,
               COALESCE(SUM(cart_uv), 0) AS cart_uv,
               COALESCE(SUM(customer_count), 0) AS customer_count,
               COUNT(DISTINCT CASE WHEN sales_qty > 0 THEN stat_date END) AS active_days
        FROM compass_sku_sales
        <if test="useDateIndex">FORCE INDEX(idx_date)</if>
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
        <if test="categories != null and categories.size() > 0">
          AND COALESCE(NULLIF(TRIM(category_name), ''), '未分类') IN
          <foreach collection="categories" item="c" open="(" separator="," close=")">#{c}</foreach>
        </if>
        <if test="keyword != null and keyword != ''">
          AND (
            msn LIKE CONCAT('%', #{keyword}, '%')
            OR osn LIKE CONCAT('%', #{keyword}, '%')
            OR product_name LIKE CONCAT('%', #{keyword}, '%')
          )
        </if>
        <if test="msns != null and msns.size() > 0">
          AND msn IN
          <foreach collection="msns" item="o" open="(" separator="," close=")">#{o}</foreach>
        </if>
        <if test="osns != null and osns.size() > 0">
          AND osn IN
          <foreach collection="osns" item="m" open="(" separator="," close=")">#{m}</foreach>
        </if>
        GROUP BY msn
        ORDER BY CASE #{sortBy}
                   WHEN 'salesQty' THEN COALESCE(SUM(sales_qty), 0)
                   WHEN 'avgPrice' THEN COALESCE(SUM(sales_amount), 0) / NULLIF(SUM(sales_qty), 0)
                   WHEN 'exposureUv' THEN COALESCE(SUM(exposure_uv), 0)
                   WHEN 'detailUv' THEN COALESCE(SUM(detail_uv), 0)
                   WHEN 'favoriteCount' THEN COALESCE(SUM(favorite_count), 0)
                   WHEN 'cartUv' THEN COALESCE(SUM(cart_uv), 0)
                   WHEN 'cartRate' THEN COALESCE(SUM(cart_uv), 0) / NULLIF(SUM(detail_uv), 0)
                   WHEN 'exposureUvValue' THEN COALESCE(SUM(sales_amount), 0) / NULLIF(SUM(exposure_uv), 0)
                   WHEN 'detailUvValue' THEN COALESCE(SUM(sales_amount), 0) / NULLIF(SUM(detail_uv), 0)
                   WHEN 'clickRate' THEN COALESCE(SUM(detail_uv), 0) / NULLIF(SUM(exposure_uv), 0)
                   WHEN 'conversionRate' THEN COALESCE(SUM(sales_qty), 0) / NULLIF(SUM(detail_uv), 0)
                   WHEN 'customerCount' THEN COALESCE(SUM(customer_count), 0)
                   ELSE COALESCE(SUM(sales_amount), 0)
                 END
                 <choose>
                   <when test="sortOrder == 'asc'">ASC</when>
                   <otherwise>DESC</otherwise>
                 </choose>,
                 COALESCE(SUM(sales_amount), 0) DESC,
                 msn
        LIMIT #{offset}, #{pageSize}
        </script>
        """
    )
    fun selectProductRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("useDateIndex") useDateIndex: Boolean,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>,
        @Param("categories") categories: List<String>?,
        @Param("keyword") keyword: String?,
        @Param("msns") msns: List<String>?,
        @Param("osns") osns: List<String>?,
        @Param("sortBy") sortBy: String,
        @Param("sortOrder") sortOrder: String,
        @Param("offset") offset: Long,
        @Param("pageSize") pageSize: Long
    ): List<CompassProductAnalysisRow>

    /**
     * 单品分析轻量聚合：只取 msn 与指标，命中覆盖索引 idx_msn_stat_metrics_v2，
     * 商品信息由 selectProductMetaRows 按当前页货号回查，避免全表回表。
     * 关键词搜索仍需商品名/款号，走 selectProductRows。
     */
    @Select(
        """
        <script>
        SELECT msn AS msn,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount,
               COALESCE(SUM(exposure_uv), 0) AS exposure_uv,
               COALESCE(SUM(detail_uv), 0) AS detail_uv,
               COALESCE(SUM(favorite_count), 0) AS favorite_count,
               COALESCE(SUM(cart_uv), 0) AS cart_uv,
               COALESCE(SUM(customer_count), 0) AS customer_count,
               COUNT(DISTINCT CASE WHEN sales_qty > 0 THEN stat_date END) AS active_days
        FROM compass_sku_sales
        <if test="useDateIndex">FORCE INDEX(idx_date)</if>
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
        <if test="categories != null and categories.size() > 0">
          AND COALESCE(NULLIF(TRIM(category_name), ''), '未分类') IN
          <foreach collection="categories" item="c" open="(" separator="," close=")">#{c}</foreach>
        </if>
        GROUP BY msn
        ORDER BY CASE #{sortBy}
                   WHEN 'salesQty' THEN COALESCE(SUM(sales_qty), 0)
                   WHEN 'avgPrice' THEN COALESCE(SUM(sales_amount), 0) / NULLIF(SUM(sales_qty), 0)
                   WHEN 'exposureUv' THEN COALESCE(SUM(exposure_uv), 0)
                   WHEN 'detailUv' THEN COALESCE(SUM(detail_uv), 0)
                   WHEN 'favoriteCount' THEN COALESCE(SUM(favorite_count), 0)
                   WHEN 'cartUv' THEN COALESCE(SUM(cart_uv), 0)
                   WHEN 'cartRate' THEN COALESCE(SUM(cart_uv), 0) / NULLIF(SUM(detail_uv), 0)
                   WHEN 'exposureUvValue' THEN COALESCE(SUM(sales_amount), 0) / NULLIF(SUM(exposure_uv), 0)
                   WHEN 'detailUvValue' THEN COALESCE(SUM(sales_amount), 0) / NULLIF(SUM(detail_uv), 0)
                   WHEN 'clickRate' THEN COALESCE(SUM(detail_uv), 0) / NULLIF(SUM(exposure_uv), 0)
                   WHEN 'conversionRate' THEN COALESCE(SUM(sales_qty), 0) / NULLIF(SUM(detail_uv), 0)
                   WHEN 'customerCount' THEN COALESCE(SUM(customer_count), 0)
                   ELSE COALESCE(SUM(sales_amount), 0)
                 END
                 <choose>
                   <when test="sortOrder == 'asc'">ASC</when>
                   <otherwise>DESC</otherwise>
                 </choose>,
                 COALESCE(SUM(sales_amount), 0) DESC,
                 msn
        LIMIT #{offset}, #{pageSize}
        </script>
        """
    )
    fun selectProductAggRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("useDateIndex") useDateIndex: Boolean,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>,
        @Param("categories") categories: List<String>?,
        @Param("sortBy") sortBy: String,
        @Param("sortOrder") sortOrder: String,
        @Param("offset") offset: Long,
        @Param("pageSize") pageSize: Long
    ): List<CompassProductAggRow>

    /** 当前页货号的商品信息（款号/名称/图片/分类），按日期索引逐货号回查。 */
    @Select(
        """
        <script>
        SELECT msn AS msn,
               MAX(osn) AS osn,
               MAX(product_name) AS product_name,
               MAX(image_url) AS image_url,
               MAX(product_link) AS product_url,
               MAX(COALESCE(NULLIF(TRIM(category_name), ''), '未分类')) AS category_name
        FROM compass_sku_sales
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
          AND msn IN
          <foreach collection="msns" item="msn" open="(" separator="," close=")">#{msn}</foreach>
        GROUP BY msn
        </script>
        """
    )
    fun selectProductMetaRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("msns") msns: List<String>
    ): List<CompassProductMetaRow>

    /**
     * 款号粒度来源：先按 msn 走覆盖索引聚合，再关联 compass_msn_summary 取款号与商品信息，
     * 由调用方按款号二次汇总（msn 汇总结果仅万余行）。
     */
    @Select(
        """
        <script>
        SELECT t.msn AS msn,
               m.osn AS osn,
               m.product_name AS product_name,
               m.image_url AS image_url,
               t.product_url AS product_url,
               m.category_name AS category_name,
               t.sales_qty AS sales_qty,
               t.sales_amount AS sales_amount,
               t.exposure_uv AS exposure_uv,
               t.detail_uv AS detail_uv,
               t.favorite_count AS favorite_count,
               t.cart_uv AS cart_uv,
               t.customer_count AS customer_count
        FROM (
          SELECT msn,
                 MAX(product_link) AS product_url,
                 COALESCE(SUM(sales_qty), 0) AS sales_qty,
                 COALESCE(SUM(sales_amount), 0) AS sales_amount,
                 COALESCE(SUM(exposure_uv), 0) AS exposure_uv,
                 COALESCE(SUM(detail_uv), 0) AS detail_uv,
                 COALESCE(SUM(favorite_count), 0) AS favorite_count,
                 COALESCE(SUM(cart_uv), 0) AS cart_uv,
                 COALESCE(SUM(customer_count), 0) AS customer_count
          FROM compass_sku_sales
          <if test="useDateIndex">FORCE INDEX(idx_date)</if>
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
          <if test="categories != null and categories.size() > 0">
            AND COALESCE(NULLIF(TRIM(category_name), ''), '未分类') IN
            <foreach collection="categories" item="c" open="(" separator="," close=")">#{c}</foreach>
          </if>
          GROUP BY msn
        ) t
        LEFT JOIN compass_msn_summary m ON m.msn = t.msn
        </script>
        """
    )
    fun selectOsnSourceRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("useDateIndex") useDateIndex: Boolean,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>,
        @Param("categories") categories: List<String>?
    ): List<CompassProductOsnSourceRow>

    /** 当前页款号/货号的动销天数：区间内有销量的自然日数 */
    @Select(
        """
        <script>
        SELECT COALESCE(NULLIF(TRIM(osn), ''), msn) AS grp,
               COUNT(DISTINCT stat_date) AS active_days
        FROM compass_sku_sales
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
          AND sales_qty &gt; 0
          AND (osn IN
          <foreach collection="keys" item="key" open="(" separator="," close=")">#{key}</foreach>
          OR msn IN
          <foreach collection="keys" item="key" open="(" separator="," close=")">#{key}</foreach>)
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
        <if test="categories != null and categories.size() > 0">
          AND COALESCE(NULLIF(TRIM(category_name), ''), '未分类') IN
          <foreach collection="categories" item="c" open="(" separator="," close=")">#{c}</foreach>
        </if>
        GROUP BY grp
        </script>
        """
    )
    fun selectOsnActiveDays(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>,
        @Param("categories") categories: List<String>?,
        @Param("keys") keys: List<String>
    ): List<CompassProductActiveDaysRow>

    /** 单品分析三级类目选项：idx_category 覆盖索引 distinct，空分类归入「未分类」 */
    @Select(
        """
        SELECT DISTINCT COALESCE(NULLIF(TRIM(category_name), ''), '未分类') AS category_name
        FROM compass_sku_sales
        ORDER BY category_name
        """
    )
    fun selectProductCategories(): List<String>

    /**
     * 货号销售对比：按货号 + 统计日期聚合全历史数据。
     * 峰值 14 天窗口与各分段指标都在服务层用这条日序列计算，20 个货号只有几百到几千行。
     */
    @Select(
        """
        <script>
        SELECT msn AS msn,
               stat_date AS stat_date,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount,
               COALESCE(SUM(exposure_uv), 0) AS exposure_uv,
               COALESCE(SUM(detail_uv), 0) AS detail_uv,
               COALESCE(SUM(cart_uv), 0) AS cart_uv
        FROM compass_sku_sales
        WHERE msn IN
        <foreach collection="msns" item="msn" open="(" separator="," close=")">#{msn}</foreach>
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
        GROUP BY msn, stat_date
        ORDER BY msn, stat_date
        </script>
        """
    )
    fun selectMsnDailySeries(
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>,
        @Param("msns") msns: List<String>
    ): List<CompassMsnDailyRow>

    /** 货号销售对比：商品信息（不限日期，历史货号也能显示款号/名称/图片） */
    @Select(
        """
        <script>
        SELECT msn AS msn,
               MAX(osn) AS osn,
               MAX(product_name) AS product_name,
               MAX(image_url) AS image_url,
               MAX(product_link) AS product_url,
               MAX(COALESCE(NULLIF(TRIM(category_name), ''), '未分类')) AS category_name
        FROM compass_sku_sales
        WHERE msn IN
        <foreach collection="msns" item="msn" open="(" separator="," close=")">#{msn}</foreach>
        GROUP BY msn
        </script>
        """
    )
    fun selectMsnMetaRows(
        @Param("msns") msns: List<String>
    ): List<CompassProductMetaRow>

    /**
     * 单品销售详情：指定货号（优先）或款号在区间内按日汇总。
     * 货号命中 idx_msn，款号命中 idx_osn_stat，均为覆盖扫描，无需强制日期索引。
     */
    @Select(
        """
        <script>
        SELECT stat_date AS stat_date,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount,
               COALESCE(SUM(exposure_uv), 0) AS exposure_uv,
               COALESCE(SUM(detail_uv), 0) AS detail_uv,
               COALESCE(SUM(favorite_count), 0) AS favorite_count,
               COALESCE(SUM(cart_uv), 0) AS cart_uv,
               COALESCE(SUM(customer_count), 0) AS customer_count
        FROM compass_sku_sales
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
          AND msn IS NOT NULL AND msn != ''
        <choose>
          <when test="msn != null and msn != ''">
            AND msn = #{msn}
          </when>
          <otherwise>
            AND osn = #{osn}
          </otherwise>
        </choose>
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
    fun selectProductDailyRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>,
        @Param("msn") msn: String?,
        @Param("osn") osn: String?
    ): List<CompassProductDailyRow>

    /**
     * 款号详情：取该款号最近日期的一条货号作为代表货号与商品信息，
     * 并统计整款货号数（走 idx_osn_stat 覆盖索引）。
     */
    @Select(
        """
        SELECT t.msn AS msn,
               t.osn AS osn,
               t.product_name AS product_name,
               t.image_url AS image_url,
               t.product_link AS product_url,
               t.category_name AS category_name,
               (SELECT COUNT(DISTINCT s.msn) FROM compass_sku_sales s WHERE s.osn = #{osn}) AS msn_count
        FROM compass_sku_sales t
        WHERE t.osn = #{osn}
          AND t.msn IS NOT NULL AND t.msn != ''
        ORDER BY t.stat_date DESC
        LIMIT 1
        """
    )
    fun selectOsnMetaRow(
        @Param("osn") osn: String
    ): CompassOsnMetaRow?

    /** 拒退分析：区间汇总（拒退数量/金额为导入时保存的罗盘字段） */
    @Select(
        """
        <script>
        SELECT COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount,
               COALESCE(SUM(reject_qty), 0) AS reject_qty,
               COALESCE(SUM(reject_amount), 0) AS reject_amount
        FROM compass_sku_sales
        <if test="useDateIndex">FORCE INDEX(idx_date)</if>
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
        </script>
        """
    )
    fun selectRejectTotals(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("useDateIndex") useDateIndex: Boolean,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>
    ): CompassRejectTotalsRow

    /** 拒退分析：按日汇总 */
    @Select(
        """
        <script>
        SELECT stat_date AS stat_date,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount,
               COALESCE(SUM(reject_qty), 0) AS reject_qty,
               COALESCE(SUM(reject_amount), 0) AS reject_amount
        FROM compass_sku_sales
        <if test="useDateIndex">FORCE INDEX(idx_date)</if>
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
        GROUP BY stat_date
        ORDER BY stat_date
        </script>
        """
    )
    fun selectRejectDailyRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("useDateIndex") useDateIndex: Boolean,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>
    ): List<CompassRejectDailyRow>

    /** 拒退分析：按仓库汇总 */
    @Select(
        """
        <script>
        SELECT CASE
               <foreach collection="rules" item="rule">
                 WHEN msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
               </foreach>
               ELSE '未配置'
               END AS warehouse,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount,
               COALESCE(SUM(reject_qty), 0) AS reject_qty,
               COALESCE(SUM(reject_amount), 0) AS reject_amount
        FROM compass_sku_sales
        <if test="useDateIndex">FORCE INDEX(idx_date)</if>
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
        GROUP BY warehouse
        ORDER BY reject_qty DESC, reject_amount DESC
        </script>
        """
    )
    fun selectRejectWarehouseRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("useDateIndex") useDateIndex: Boolean,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>
    ): List<CompassRejectWarehouseRow>

    /** 拒退分析：按拒退率降序的 Top 货号 */
    @Select(
        """
        <script>
        SELECT msn AS msn,
               MAX(osn) AS osn,
               MAX(product_name) AS product_name,
               MAX(image_url) AS image_url,
               MAX(category_name) AS category_name,
               CASE
               <foreach collection="rules" item="rule">
                 WHEN msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
               </foreach>
               ELSE '未配置'
               END AS warehouse,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount,
               COALESCE(SUM(reject_qty), 0) AS reject_qty,
               COALESCE(SUM(reject_amount), 0) AS reject_amount
        FROM compass_sku_sales
        <if test="useDateIndex">FORCE INDEX(idx_date)</if>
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
        GROUP BY msn, warehouse
        HAVING COALESCE(SUM(sales_qty), 0) >= #{minSalesQty}
        ORDER BY CASE WHEN SUM(sales_qty) > 0 THEN SUM(reject_qty) / SUM(sales_qty) ELSE 0 END DESC,
                 SUM(reject_qty) DESC, SUM(reject_amount) DESC
        LIMIT #{limit}
        </script>
        """
    )
    fun selectRejectMsnRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("useDateIndex") useDateIndex: Boolean,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("warehouses") warehouses: List<String>,
        @Param("minSalesQty") minSalesQty: java.math.BigDecimal,
        @Param("limit") limit: Int
    ): List<CompassRejectMsnRow>
}
