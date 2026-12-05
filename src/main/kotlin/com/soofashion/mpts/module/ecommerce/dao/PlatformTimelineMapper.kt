package com.soofashion.mpts.module.ecommerce.dao

import com.soofashion.mpts.module.ecommerce.dto.PlatformDailyRow
import com.soofashion.mpts.module.ecommerce.dto.PlatformDateRange
import com.soofashion.mpts.module.ecommerce.dto.PlatformWarehouseRule
import com.soofashion.mpts.module.ecommerce.dto.VipGroupDailyRow
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 平台销售对比时间轴聚合（只读）。
 * 各平台统一输出 曝光UV / 商详UV / 销售额 / 销售量 / 客户数 五项可加指标，
 * 转化率由 service 按平台口径计算；平台不支持的指标返回 0。
 */
@Mapper
interface PlatformTimelineMapper {

    @Select(
        """
        SELECT prefix AS prefix, warehouse_name AS group_name
        FROM warehouse_prefix_config
        WHERE TRIM(prefix) != ''
        ORDER BY CHAR_LENGTH(prefix) DESC
        """
    )
    fun selectWarehouseRules(): List<PlatformWarehouseRule>

    @Select(
        """
        SELECT DISTINCT warehouse_name
        FROM warehouse_prefix_config
        WHERE TRIM(warehouse_name) != ''
        ORDER BY warehouse_name
        """
    )
    fun selectWarehouseGroups(): List<String>

    @Select(
        """
        <script>
        SELECT stat_date AS stat_date,
               #{shop} AS shop,
               COALESCE(SUM(exposure_uv), 0) AS exposure_uv,
               COALESCE(SUM(detail_uv), 0) AS detail_uv,
               COALESCE(SUM(sales_amount), 0) AS sales_amount,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(customer_count), 0) AS customer_count
        FROM compass_sku_sales
        <if test="useDateIndex">FORCE INDEX(idx_date)</if>
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
          AND msn IS NOT NULL AND msn != ''
        <if test="mainOnly">
          AND (
            CASE
            <foreach collection="rules" item="rule">
              WHEN msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
            </foreach>
            ELSE '未配置'
            END
          ) LIKE CONCAT(#{mainPrefix}, '%')
        </if>
        GROUP BY stat_date
        ORDER BY stat_date
        </script>
        """
    )
    fun selectVipDaily(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("useDateIndex") useDateIndex: Boolean,
        @Param("rules") rules: List<PlatformWarehouseRule>,
        @Param("mainOnly") mainOnly: Boolean,
        @Param("mainPrefix") mainPrefix: String,
        @Param("shop") shop: String
    ): List<PlatformDailyRow>

    /** 唯品会按仓库组逐日汇总销售额（日报表用，不区分全品牌维度） */
    @Select(
        """
        <script>
        SELECT stat_date AS stat_date,
               CASE
               <foreach collection="rules" item="rule">
                 WHEN msn LIKE CONCAT(#{rule.prefix}, '%') THEN #{rule.groupName}
               </foreach>
               ELSE '未配置'
               END AS group_name,
               COALESCE(SUM(sales_amount), 0) AS sales_amount
        FROM compass_sku_sales
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
          AND msn IS NOT NULL AND msn != ''
        GROUP BY stat_date, group_name
        ORDER BY stat_date
        </script>
        """
    )
    fun selectVipDailyByGroup(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("rules") rules: List<PlatformWarehouseRule>
    ): List<VipGroupDailyRow>

    @Select(
        """
        <script>
        SELECT stat_date AS stat_date,
               store_name AS shop,
               COALESCE(SUM(page_views), 0) AS exposure_uv,
               COALESCE(SUM(visitors), 0) AS detail_uv,
               COALESCE(SUM(pay_amount), 0) AS sales_amount,
               COALESCE(SUM(pay_items), 0) AS sales_qty,
               COALESCE(SUM(pay_buyers), 0) AS customer_count
        FROM tmall_daily_sales
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
        <if test="stores != null and stores.size() > 0">
          AND store_name IN
          <foreach collection="stores" item="store" open="(" separator="," close=")">#{store}</foreach>
        </if>
        GROUP BY stat_date, store_name
        ORDER BY stat_date, store_name
        </script>
        """
    )
    fun selectTmallDaily(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("stores") stores: List<String>
    ): List<PlatformDailyRow>

    @Select(
        """
        <script>
        SELECT stat_date AS stat_date,
               '' AS shop,
               0 AS exposure_uv,
               COALESCE(SUM(visitors), 0) AS detail_uv,
               COALESCE(SUM(sales_amount), 0) AS sales_amount,
               COALESCE(SUM(order_count), 0) AS sales_qty,
               COALESCE(SUM(buyer_count), 0) AS customer_count
        FROM pdd_daily_sales
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
        GROUP BY stat_date
        ORDER BY stat_date
        </script>
        """
    )
    fun selectPddDaily(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate
    ): List<PlatformDailyRow>

    /** 爱库存：日期按下单时间，排除取消（售后退款行不计为取消，与销售分析口径一致） */
    @Select(
        """
        <script>
        SELECT DATE(o.order_create_time) AS stat_date,
               '' AS shop,
               0 AS exposure_uv,
               0 AS detail_uv,
               COALESCE(SUM(i.real_pay_amount), 0) AS sales_amount,
               COALESCE(SUM(i.sku_num), 0) AS sales_qty,
               0 AS customer_count
        FROM aikucun_order_item i
        JOIN aikucun_order o ON o.order_no = i.order_no
        WHERE o.order_create_time >= #{startTime}
          AND o.order_create_time &lt; #{endTime}
          AND NOT ((o.status = 3 OR COALESCE(i.sku_order_status, 0) IN (6, 7))
                   AND COALESCE(i.cancel_reason, '') NOT LIKE '%退%')
        GROUP BY DATE(o.order_create_time)
        ORDER BY stat_date
        </script>
        """
    )
    fun selectAikucunDaily(
        @Param("startTime") startTime: LocalDateTime,
        @Param("endTime") endTime: LocalDateTime
    ): List<PlatformDailyRow>

    /** 爱库存：日报表口径，按下单时间汇总并包含取消单 */
    @Select(
        """
        <script>
        SELECT DATE(o.order_create_time) AS stat_date,
               '' AS shop,
               0 AS exposure_uv,
               0 AS detail_uv,
               COALESCE(SUM(i.real_pay_amount), 0) AS sales_amount,
               COALESCE(SUM(i.sku_num), 0) AS sales_qty,
               0 AS customer_count
        FROM aikucun_order_item i
        JOIN aikucun_order o ON o.order_no = i.order_no
        WHERE o.order_create_time >= #{startTime}
          AND o.order_create_time &lt; #{endTime}
        GROUP BY DATE(o.order_create_time)
        ORDER BY stat_date
        </script>
        """
    )
    fun selectAikucunDailyWithCancelled(
        @Param("startTime") startTime: LocalDateTime,
        @Param("endTime") endTime: LocalDateTime
    ): List<PlatformDailyRow>

    @Select("SELECT MIN(stat_date) AS earliest, MAX(stat_date) AS latest FROM compass_sku_sales")
    fun selectVipDateRange(): PlatformDateRange

    @Select("SELECT MIN(stat_date) AS earliest, MAX(stat_date) AS latest FROM tmall_daily_sales")
    fun selectTmallDateRange(): PlatformDateRange

    @Select("SELECT MIN(stat_date) AS earliest, MAX(stat_date) AS latest FROM pdd_daily_sales")
    fun selectPddDateRange(): PlatformDateRange

    @Select(
        """
        SELECT MIN(DATE(order_create_time)) AS earliest, MAX(DATE(order_create_time)) AS latest
        FROM aikucun_order
        """
    )
    fun selectAikucunDateRange(): PlatformDateRange

    @Select(
        """
        SELECT DISTINCT store_name
        FROM tmall_daily_sales
        WHERE store_name IS NOT NULL AND TRIM(store_name) != ''
        ORDER BY store_name
        """
    )
    fun selectTmallStores(): List<String>
}
