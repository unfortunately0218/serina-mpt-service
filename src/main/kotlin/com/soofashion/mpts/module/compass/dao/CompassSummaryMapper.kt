package com.soofashion.mpts.module.compass.dao

import com.soofashion.mpts.module.compass.dto.CompassActiveCategoryRow
import com.soofashion.mpts.module.compass.dto.CompassActiveCountRow
import com.soofashion.mpts.module.compass.dto.CompassAnalysisCategoryRow
import com.soofashion.mpts.module.compass.dto.CompassAnalysisDailyRow
import com.soofashion.mpts.module.compass.dto.CompassAnalysisPriceBandRow
import com.soofashion.mpts.module.compass.dto.CompassAnalysisTotalsRow
import com.soofashion.mpts.module.compass.dto.CompassCategoryDailyTotal
import com.soofashion.mpts.module.compass.dto.CompassCategoryTrendRow
import com.soofashion.mpts.module.compass.dto.CompassNewProductRow
import com.soofashion.mpts.module.compass.dto.CompassSupplierUnsetMsnRow
import com.soofashion.mpts.module.compass.dto.CompassWarehouseDailyRow
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 罗盘分析汇总查询：读取预聚合表，避免对百万级明细做全区间扫描。
 * 汇总表由 CompassSummaryService 在导入/分仓规则变更后重建，重建期间读取旧快照。
 */
@Mapper
interface CompassSummaryMapper {

    /** 区间汇总（动销数另查 compass_active_msn_day） */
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
               COALESCE(SUM(brand_new_customer_count), 0) AS brand_new_customer_count
        FROM compass_daily_summary
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
        <if test="warehouses != null and warehouses.size() > 0">
          AND warehouse IN
          <foreach collection="warehouses" item="w" open="(" separator="," close=")">#{w}</foreach>
        </if>
        </script>
        """
    )
    fun selectTotals(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("warehouses") warehouses: List<String>
    ): CompassAnalysisTotalsRow

    /** 区间销售额（新品销售占比分母） */
    @Select(
        """
        <script>
        SELECT COALESCE(SUM(sales_amount), 0)
        FROM compass_daily_summary
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
        <if test="warehouses != null and warehouses.size() > 0">
          AND warehouse IN
          <foreach collection="warehouses" item="w" open="(" separator="," close=")">#{w}</foreach>
        </if>
        </script>
        """
    )
    fun selectSalesAmount(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("warehouses") warehouses: List<String>
    ): BigDecimal?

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
        FROM compass_daily_summary
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
        <if test="warehouses != null and warehouses.size() > 0">
          AND warehouse IN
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
        @Param("warehouses") warehouses: List<String>
    ): List<CompassAnalysisDailyRow>

    /** 各仓销售时间轴：按日 × 仓库汇总销售与流量 */
    @Select(
        """
        <script>
        SELECT stat_date AS stat_date,
               warehouse AS warehouse,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount,
               COALESCE(SUM(exposure_uv), 0) AS exposure_uv,
               COALESCE(SUM(detail_uv), 0) AS detail_uv,
               COALESCE(SUM(cart_uv), 0) AS cart_uv,
               COALESCE(SUM(customer_count), 0) AS customer_count
        FROM compass_daily_summary
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
        <if test="warehouses != null and warehouses.size() > 0">
          AND warehouse IN
          <foreach collection="warehouses" item="w" open="(" separator="," close=")">#{w}</foreach>
        </if>
        GROUP BY stat_date, warehouse
        ORDER BY stat_date
        </script>
        """
    )
    fun selectWarehouseDailyRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("warehouses") warehouses: List<String>
    ): List<CompassWarehouseDailyRow>

    /** 区间按三级分类汇总 */
    @Select(
        """
        <script>
        SELECT category_name AS name,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount,
               COALESCE(SUM(exposure_uv), 0) AS exposure_uv,
               COALESCE(SUM(detail_uv), 0) AS detail_uv,
               COALESCE(SUM(favorite_count), 0) AS favorite_count,
               COALESCE(SUM(cart_uv), 0) AS cart_uv,
               COALESCE(SUM(customer_count), 0) AS customer_count
        FROM compass_daily_summary
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
        <if test="warehouses != null and warehouses.size() > 0">
          AND warehouse IN
          <foreach collection="warehouses" item="w" open="(" separator="," close=")">#{w}</foreach>
        </if>
        GROUP BY category_name
        ORDER BY SUM(sales_amount) DESC
        </script>
        """
    )
    fun selectCategoryRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("warehouses") warehouses: List<String>
    ): List<CompassAnalysisCategoryRow>

    /** 单个三级分类按日趋势（汇总表口径） */
    @Select(
        """
        <script>
        SELECT stat_date AS statDate,
               COALESCE(SUM(sales_amount), 0) AS salesAmount,
               COALESCE(SUM(sales_qty), 0) AS salesQty
        FROM compass_daily_summary
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
          AND COALESCE(NULLIF(TRIM(category_name), ''), '未分类') = #{categoryName}
        <if test="warehouses != null and warehouses.size() > 0">
          AND warehouse IN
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
        FROM compass_daily_summary
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
        <if test="warehouses != null and warehouses.size() > 0">
          AND warehouse IN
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
        @Param("warehouses") warehouses: List<String>
    ): List<CompassCategoryDailyTotal>

    /** 区间动销货号/款号去重计数 */
    @Select(
        """
        <script>
        SELECT COUNT(DISTINCT msn) AS active_msns,
               COUNT(DISTINCT osn) AS active_styles
        FROM compass_active_msn_day
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
        <if test="warehouses != null and warehouses.size() > 0">
          AND warehouse IN
          <foreach collection="warehouses" item="w" open="(" separator="," close=")">#{w}</foreach>
        </if>
        </script>
        """
    )
    fun selectActiveCounts(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("warehouses") warehouses: List<String>
    ): CompassActiveCountRow

    /** 区间按三级分类的动销货号/款号去重计数 */
    @Select(
        """
        <script>
        SELECT category_name AS name,
               COUNT(DISTINCT msn) AS active_msns,
               COUNT(DISTINCT osn) AS active_styles
        FROM compass_active_msn_day
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
        <if test="warehouses != null and warehouses.size() > 0">
          AND warehouse IN
          <foreach collection="warehouses" item="w" open="(" separator="," close=")">#{w}</foreach>
        </if>
        GROUP BY category_name
        </script>
        """
    )
    fun selectActiveCategoryRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("warehouses") warehouses: List<String>
    ): List<CompassActiveCategoryRow>

    /** 区间价格段汇总（分档在明细行粒度完成） */
    @Select(
        """
        <script>
        SELECT price_band AS name,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount
        FROM compass_price_band_summary
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
        <if test="warehouses != null and warehouses.size() > 0">
          AND warehouse IN
          <foreach collection="warehouses" item="w" open="(" separator="," close=")">#{w}</foreach>
        </if>
        GROUP BY price_band
        </script>
        """
    )
    fun selectPriceBandRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("warehouses") warehouses: List<String>
    ): List<CompassAnalysisPriceBandRow>

    /**
     * 区间按供应商汇总：读取货号级日汇总 + 货号供应商映射，
     * 供应商维护在款号上，映射表按 product_sku 展开，避免逐行回查商品资料。
     */
    @Select(
        """
        <script>
        SELECT COALESCE(NULLIF(TRIM(m.supplier), ''), '未设置供应商') AS name,
               COALESCE(SUM(d.sales_qty), 0) AS sales_qty,
               COALESCE(SUM(d.sales_amount), 0) AS sales_amount,
               COALESCE(SUM(d.exposure_uv), 0) AS exposure_uv,
               COALESCE(SUM(d.detail_uv), 0) AS detail_uv,
               COALESCE(SUM(d.favorite_count), 0) AS favorite_count,
               COALESCE(SUM(d.cart_uv), 0) AS cart_uv,
               COALESCE(SUM(d.customer_count), 0) AS customer_count,
               COUNT(DISTINCT CASE WHEN d.sales_qty > 0 AND d.osn != '' THEN d.osn END) AS active_styles,
               COUNT(DISTINCT CASE WHEN d.sales_qty > 0 THEN d.msn END) AS active_msns
        FROM compass_msn_sales_daily d
        LEFT JOIN compass_msn_supplier m ON m.msn = d.msn
        WHERE d.stat_date BETWEEN #{startDate} AND #{endDate}
        <if test="warehouses != null and warehouses.size() > 0">
          AND d.warehouse IN
          <foreach collection="warehouses" item="w" open="(" separator="," close=")">#{w}</foreach>
        </if>
        GROUP BY name
        ORDER BY SUM(d.sales_amount) DESC
        </script>
        """
    )
    fun selectSupplierDailyRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("warehouses") warehouses: List<String>
    ): List<CompassAnalysisCategoryRow>

    /** 「未设置供应商」货号明细：口径与供应商汇总一致，仅取映射缺失或供应商为空的货号 */
    @Select(
        """
        <script>
        SELECT d.msn AS msn,
               COALESCE(MAX(d.osn), '') AS osn,
               COALESCE(MAX(c.product_name), '') AS product_name,
               COALESCE(MAX(NULLIF(TRIM(c.category_name), '')), '未分类') AS category_name,
               COALESCE(SUM(d.sales_qty), 0) AS sales_qty,
               COALESCE(SUM(d.sales_amount), 0) AS sales_amount,
               COALESCE(SUM(d.exposure_uv), 0) AS exposure_uv,
               COALESCE(SUM(d.detail_uv), 0) AS detail_uv,
               COALESCE(SUM(d.customer_count), 0) AS customer_count
        FROM compass_msn_sales_daily d
        LEFT JOIN compass_msn_supplier m ON m.msn = d.msn
        LEFT JOIN compass_msn_summary c ON c.msn = d.msn
        WHERE d.stat_date BETWEEN #{startDate} AND #{endDate}
          AND m.supplier IS NULL
        <if test="warehouses != null and warehouses.size() > 0">
          AND d.warehouse IN
          <foreach collection="warehouses" item="w" open="(" separator="," close=")">#{w}</foreach>
        </if>
        GROUP BY d.msn
        ORDER BY SUM(d.sales_amount) DESC
        </script>
        """
    )
    fun selectUnsetSupplierMsnRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("warehouses") warehouses: List<String>
    ): List<CompassSupplierUnsetMsnRow>

    /**
     * 新品批次：首日来自 compass_msn_summary，动销指标回明细表按货号聚合。
     * 明细侧依赖 idx_msn_stat_metrics 覆盖索引，只读索引不回表。
     */
    @Select(
        """
        <script>
        SELECT c.msn AS msn,
               c.first_date AS first_date,
               c.osn AS osn,
               c.product_name AS product_name,
               c.image_url AS image_url,
               c.category_name AS category_name,
               COALESCE(SUM(a.sales_qty), 0) AS sales_qty,
               COALESCE(SUM(a.sales_amount), 0) AS sales_amount,
               COALESCE(SUM(a.exposure_uv), 0) AS exposure_uv,
               COALESCE(SUM(a.detail_uv), 0) AS detail_uv,
               COALESCE(SUM(a.customer_count), 0) AS customer_count
        FROM compass_msn_summary c
        LEFT JOIN compass_sku_sales a
          ON a.msn = c.msn
          AND a.stat_date BETWEEN #{activityStart} AND #{activityEnd}
        WHERE c.first_date BETWEEN #{cohortStart} AND #{cohortEnd}
        <if test="warehouses != null and warehouses.size() > 0">
          AND c.warehouse IN
          <foreach collection="warehouses" item="w" open="(" separator="," close=")">#{w}</foreach>
        </if>
        GROUP BY c.msn, c.first_date, c.osn, c.product_name, c.image_url, c.category_name
        ORDER BY COALESCE(SUM(a.sales_amount), 0) DESC, c.first_date DESC
        </script>
        """
    )
    fun selectNewProductCohortRows(
        @Param("cohortStart") cohortStart: LocalDate,
        @Param("cohortEnd") cohortEnd: LocalDate,
        @Param("activityStart") activityStart: LocalDate,
        @Param("activityEnd") activityEnd: LocalDate,
        @Param("warehouses") warehouses: List<String>
    ): List<CompassNewProductRow>
}
