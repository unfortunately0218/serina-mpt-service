package com.soofashion.mpts.module.product.dao

import com.soofashion.mpts.module.product.dto.ProductSalesStatsRow
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 商品列表销量统计（只读）。
 *
 * 口径：
 * - 唯品会：compass_sku_sales 按货号粒度落库，其 osn 即款号，与 product.msn 对应；
 *   窗口以罗盘最新统计日期为锚点（近 7 天 = 最新日往前 7 个统计日）。
 * - 爱库存：aikucun_order_item.mer_style_no 即款号，排除真正取消的订单/商品行
 *   （售后退款不算取消，照常计入）；窗口以今天为锚点。
 */
@Mapper
interface ProductSalesStatsMapper {

    /** 罗盘最新统计日期（无数据时返回 null） */
    @Select("SELECT MAX(stat_date) FROM compass_sku_sales")
    fun selectLatestCompassDate(): LocalDate?

    @Select(
        """
        <script>
        SELECT osn AS code,
               COALESCE(SUM(CASE WHEN stat_date &gt;= #{start7} THEN sales_qty ELSE 0 END), 0) AS quantity_7d,
               COALESCE(SUM(sales_qty), 0) AS quantity_30d
        FROM compass_sku_sales
        WHERE osn IN
        <foreach collection="msns" item="msn" open="(" separator="," close=")">#{msn}</foreach>
          AND stat_date BETWEEN #{start30} AND #{endDate}
        GROUP BY osn
        </script>
        """
    )
    fun selectCompassQuantities(
        @Param("msns") msns: List<String>,
        @Param("start7") start7: LocalDate,
        @Param("start30") start30: LocalDate,
        @Param("endDate") endDate: LocalDate
    ): List<ProductSalesStatsRow>

    @Select(
        """
        <script>
        SELECT i.mer_style_no AS code,
               COALESCE(SUM(CASE WHEN o.order_create_time &gt;= #{start7} THEN i.sku_num ELSE 0 END), 0) AS quantity_7d,
               COALESCE(SUM(i.sku_num), 0) AS quantity_30d
        FROM aikucun_order_item i
        JOIN aikucun_order o ON o.order_no = i.order_no
        WHERE i.mer_style_no IN
        <foreach collection="msns" item="msn" open="(" separator="," close=")">#{msn}</foreach>
          AND o.order_create_time &gt;= #{start30}
          AND o.order_create_time &lt; #{endTime}
          AND NOT ((o.status = 3 OR COALESCE(i.sku_order_status, 0) IN (6, 7))
                   AND COALESCE(i.cancel_reason, '') NOT LIKE '%退%')
        GROUP BY i.mer_style_no
        </script>
        """
    )
    fun selectAikucunQuantities(
        @Param("msns") msns: List<String>,
        @Param("start7") start7: LocalDateTime,
        @Param("start30") start30: LocalDateTime,
        @Param("endTime") endTime: LocalDateTime
    ): List<ProductSalesStatsRow>

    /**
     * 聚水潭订单销量：仅统计唯品会/爱库存/线下店铺之外的平台站点，
     * 状态只取已发货、发货中、已付款待审核；按款号 osn + 平台站点 + 店铺名称汇总，
     * 列表上因此能精确到具体店铺（如淘宝天猫下的天猫旗舰店 / 淘宝C店企业店）。
     */
    @Select(
        """
        <script>
        SELECT osn AS code,
               COALESCE(platform_site, '其他平台') AS platform,
               COALESCE(shop_name, '') AS shop_name,
               COALESCE(SUM(CASE WHEN order_time &gt;= #{start7} THEN COALESCE(quantity, 0) ELSE 0 END), 0) AS quantity_7d,
               COALESCE(SUM(COALESCE(quantity, 0)), 0) AS quantity_30d
        FROM jst_order
        WHERE osn IN
        <foreach collection="msns" item="msn" open="(" separator="," close=")">#{msn}</foreach>
          AND order_time &gt;= #{start30}
          AND order_time &lt; #{endTime}
          AND status IN ('已发货', '发货中', '已付款待审核')
          AND (platform_site IS NULL OR platform_site NOT IN ('唯品会', '爱库存', '线下店铺'))
        GROUP BY osn, COALESCE(platform_site, '其他平台'), COALESCE(shop_name, '')
        ORDER BY quantity_30d DESC
        </script>
        """
    )
    fun selectJstQuantities(
        @Param("msns") msns: List<String>,
        @Param("start7") start7: LocalDateTime,
        @Param("start30") start30: LocalDateTime,
        @Param("endTime") endTime: LocalDateTime
    ): List<ProductSalesStatsRow>
}
