package com.soofashion.mpts.module.compass.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.compass.dto.CodeFirstDateRow
import com.soofashion.mpts.module.compass.dto.CompassDashboardBreakdownRow
import com.soofashion.mpts.module.compass.dto.CompassDashboardDailyRow
import com.soofashion.mpts.module.compass.dto.WarehousePrefixRule
import com.soofashion.mpts.module.compass.entity.CompassSkuSalesEntity
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import java.time.LocalDate
import java.time.LocalDateTime

@Mapper
interface CompassSkuSalesMapper : BaseMapper<CompassSkuSalesEntity> {

    /**
     * 批量 upsert：命中 UK(stat_date,product_id) 时更新全部快照/指标列与批次/导入审计列。
     * 唯一键是 商品ID+日期：同一货号可能对应多个商品ID，同一天会各占一行。
     */
    @Insert(
        """
        <script>
        INSERT INTO compass_sku_sales
          (stat_date, product_id, product_name, msn, osn, spu_id, image_url, goods_type,
           product_status, category_id, category_name, brand_sn, brand_name, detail_uv, exposure_uv,
           favorite_count, cart_uv, interest_count, sales_amount, sales_qty, reject_qty, reject_amount,
           customer_count, brand_new_customer_count, on_sale_stock, product_link, batch_no, imported_at, imported_by)
        VALUES
        <foreach collection="list" item="r" separator=",">
          (#{r.statDate},#{r.productId},#{r.productName},#{r.msn},#{r.osn},#{r.spuId},#{r.imageUrl},#{r.goodsType},
           #{r.productStatus},#{r.categoryId},#{r.categoryName},#{r.brandSn},#{r.brandName},#{r.detailUv},#{r.exposureUv},
           #{r.favoriteCount},#{r.cartUv},#{r.interestCount},#{r.salesAmount},#{r.salesQty},#{r.rejectQty},#{r.rejectAmount},
           #{r.customerCount},#{r.brandNewCustomerCount},#{r.onSaleStock},#{r.productLink},#{r.batchNo},#{r.importedAt},
           #{r.importedBy})
        </foreach>
        ON DUPLICATE KEY UPDATE
          product_id = VALUES(product_id),
          product_name = VALUES(product_name),
          osn = VALUES(osn),
          spu_id = VALUES(spu_id),
          image_url = VALUES(image_url),
          goods_type = VALUES(goods_type),
          product_status = VALUES(product_status),
          category_id = VALUES(category_id),
          category_name = VALUES(category_name),
          brand_sn = VALUES(brand_sn),
          brand_name = VALUES(brand_name),
          detail_uv = VALUES(detail_uv),
          exposure_uv = VALUES(exposure_uv),
          favorite_count = VALUES(favorite_count),
          cart_uv = VALUES(cart_uv),
          interest_count = VALUES(interest_count),
          sales_amount = VALUES(sales_amount),
          sales_qty = VALUES(sales_qty),
          reject_qty = VALUES(reject_qty),
          reject_amount = VALUES(reject_amount),
          customer_count = VALUES(customer_count),
          brand_new_customer_count = VALUES(brand_new_customer_count),
          on_sale_stock = VALUES(on_sale_stock),
          product_link = VALUES(product_link),
          batch_no = VALUES(batch_no),
          imported_at = VALUES(imported_at),
          imported_by = VALUES(imported_by)
        </script>
        """
    )
    fun batchUpsert(@Param("list") list: List<CompassSkuSalesEntity>): Int

    /**
     * 查询某统计日期下已存在的商品ID集合，用于在 upsert 前区分 inserted / updated（幂等统计）。
     */
    @Select(
        """
        <script>
        SELECT product_id FROM compass_sku_sales
        WHERE stat_date = #{date} AND product_id IN
        <foreach collection="productIds" item="p" open="(" separator="," close=")">#{p}</foreach>
        </script>
        """
    )
    fun selectExistingProductIds(
        @Param("date") date: LocalDate,
        @Param("productIds") productIds: List<String>
    ): List<String>

    /**
     * 货号首次上架日期：优先取罗盘导出的「首次上架时间」(compass_msn_shelf)，
     * 老数据没有该字段时回退到最早统计日期。
     */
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

    /** 最近 N 个有数据的统计日期（倒序） */
    @Select("SELECT DISTINCT stat_date FROM compass_sku_sales ORDER BY stat_date DESC LIMIT #{days}")
    fun selectRecentStatDates(@Param("days") days: Int): List<LocalDate>

    /** 指定日期之前的最近统计日期（环比基准） */
    @Select("SELECT MAX(stat_date) FROM compass_sku_sales WHERE stat_date < #{date}")
    fun selectPreviousStatDate(@Param("date") date: LocalDate): LocalDate?

    @Select("SELECT MAX(imported_at) FROM compass_sku_sales")
    fun selectMaxImportedAt(): LocalDateTime?

    /**
     * 某导入批次里每个货号（款号 + 货号）对应的唯品会商品图片地址。
     *
     * 用于导入后置任务：货号在系统中没有列表图时，用唯品会图片还原作为系统列表图。
     * 返回 Map 而非 DTO，避免 MyBatis 构造器映射对 Kotlin data class 的字段顺序敏感。
     */
    @Select(
        """
        SELECT osn AS osn,
               msn AS msn,
               MAX(image_url) AS image_url
        FROM compass_sku_sales
        WHERE batch_no = #{batchNo}
          AND osn IS NOT NULL AND osn != ''
          AND msn IS NOT NULL AND msn != ''
          AND image_url IS NOT NULL AND image_url != ''
        GROUP BY osn, msn
        """
    )
    fun selectBatchMsnImages(@Param("batchNo") batchNo: String): List<Map<String, Any?>>

    /**
     * 首页看板：按日期 + 款号前缀分仓聚合罗盘销售数据。
     * 前缀规则由调用方按长度倒序传入，CASE 顺序即最长前缀优先。
     */
    @Select(
        """
        <script>
        SELECT stat_date AS stat_date,
               CASE
               <foreach collection="rules" item="rule">
                 WHEN msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
               </foreach>
               ELSE '未配置'
               END AS warehouse_name,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount,
               COALESCE(SUM(exposure_uv), 0) AS exposure_uv,
               COALESCE(SUM(detail_uv), 0) AS detail_uv,
               COALESCE(SUM(favorite_count), 0) AS favorite_count,
               COALESCE(SUM(cart_uv), 0) AS cart_uv,
               COUNT(DISTINCT CASE WHEN sales_qty > 0 THEN osn END) AS active_styles,
               COUNT(DISTINCT CASE WHEN sales_qty > 0 THEN msn END) AS active_msns,
               MAX(MAX(imported_at)) OVER () AS latest_imported_at
        FROM compass_sku_sales
        <if test="useDateIndex">FORCE INDEX(idx_date)</if>
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
          AND msn IS NOT NULL AND msn != ''
        GROUP BY stat_date, warehouse_name
        ORDER BY stat_date, warehouse_name
        </script>
        """
    )
    fun selectDashboardDailyRows(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("useDateIndex") useDateIndex: Boolean
    ): List<CompassDashboardDailyRow>

    /**
     * 主仓最新日品类聚合（按销售额降序）。
     */
    @Select(
        """
        <script>
        SELECT COALESCE(NULLIF(TRIM(category_name), ''), '未分类') AS name,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount
        FROM compass_sku_sales
        WHERE stat_date = #{date}
          AND msn IS NOT NULL AND msn != ''
          AND (
            CASE
            <foreach collection="rules" item="rule">
              WHEN msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
            </foreach>
            ELSE '未配置'
            END
          ) = #{mainGroup}
        GROUP BY name
        ORDER BY sales_amount DESC
        </script>
        """
    )
    fun selectMainCategoryRows(
        @Param("date") date: LocalDate,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("mainGroup") mainGroup: String
    ): List<CompassDashboardBreakdownRow>

    /**
     * 主仓最新日价格段聚合（按行件单价分档，仅统计有销量的行）。
     */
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
        WHERE stat_date = #{date}
          AND sales_qty > 0
          AND msn IS NOT NULL AND msn != ''
          AND (
            CASE
            <foreach collection="rules" item="rule">
              WHEN msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
            </foreach>
            ELSE '未配置'
            END
          ) = #{mainGroup}
        GROUP BY name
        </script>
        """
    )
    fun selectMainPriceBandRows(
        @Param("date") date: LocalDate,
        @Param("rules") rules: List<WarehousePrefixRule>,
        @Param("mainGroup") mainGroup: String
    ): List<CompassDashboardBreakdownRow>
}
