package com.soofashion.mpts.module.aikucun.dao

import com.soofashion.mpts.module.aikucun.dto.AikucunSalesActivityRow
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesCategoryOptionRow
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesDimensionRow
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesProductRow
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesRegionRow
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesStatusRow
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesTotalsRow
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesTrendRow
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import java.time.LocalDateTime

/**
 * 爱库存销售分析聚合（只读）。
 *
 * 口径：
 * - 日期按下单时间 order_create_time（区间左闭右开）；
 * - 取消仅指订单 status=3 或商品行 sku_order_status 6/7，且取消原因不含“退”；
 *   售后退款行（sku_order_status 6/7 且 cancel_reason 含“退”）平台同样把订单标记为已取消，
 *   但它属于成交后的退款，不计为取消：销售额/销量照常计入，退款金额取 refund_amount；
 * - gross_quantity / gross_sales_amount 为不做取消排除的「取消前」口径；
 * - 销售额取商品行实付金额 real_pay_amount（未扣退款），退款金额单独汇总；
 * - 品类取爱库存平台商品三级类目（aikucun_product），itemCode 优先、款号兜底，未匹配归入“未匹配品类”。
 *
 * 本地 product 表为 utf8mb4_general_ci，aikucun 表为 utf8mb4_0900_ai_ci，
 * 跨表 join 显式 COLLATE，避免 collation mix 报错。
 */
@Mapper
interface AikucunSalesAnalyticsMapper {

    @Select(
        """
        <script>
        SELECT COUNT(DISTINCT CASE WHEN is_cancel = 0 THEN order_no END) AS order_count,
               COUNT(DISTINCT CASE WHEN is_cancel = 0 THEN NULLIF(buyer_id, '') END) AS buyer_count,
               COUNT(DISTINCT CASE WHEN is_cancel = 0 THEN product_key END) AS product_count,
               COALESCE(SUM(CASE WHEN is_cancel = 0 THEN sku_num ELSE 0 END), 0) AS quantity,
               COALESCE(SUM(sku_num), 0) AS gross_quantity,
               COALESCE(SUM(CASE WHEN is_cancel = 0 THEN real_pay_amount ELSE 0 END), 0) AS sales_amount,
               COALESCE(SUM(real_pay_amount), 0) AS gross_sales_amount,
               COALESCE(SUM(CASE WHEN is_cancel = 0 THEN refund_amount ELSE 0 END), 0) AS refund_amount
        FROM (
          SELECT o.order_no,
                 o.buyer_id,
                 COALESCE(NULLIF(i.item_code, ''), NULLIF(i.mer_style_no, ''),
                          NULLIF(i.barcode, ''), i.goods_name) AS product_key,
                 i.sku_num,
                 i.real_pay_amount,
                 i.refund_amount,
                 CASE WHEN (o.status = 3 OR COALESCE(i.sku_order_status, 0) IN (6, 7))
                           AND COALESCE(i.cancel_reason, '') NOT LIKE '%退%'
                      THEN 1 ELSE 0 END AS is_cancel
          FROM aikucun_order_item i
          JOIN aikucun_order o ON o.order_no = i.order_no
          WHERE o.order_create_time >= #{startTime}
            AND o.order_create_time &lt; #{endTime}
        ) t
        </script>
        """
    )
    fun selectTotals(
        @Param("startTime") startTime: LocalDateTime,
        @Param("endTime") endTime: LocalDateTime
    ): AikucunSalesTotalsRow

    @Select(
        """
        <script>
        SELECT DATE(o.order_create_time) AS stat_date,
               COUNT(DISTINCT o.order_no) AS order_count,
               COALESCE(SUM(i.sku_num), 0) AS quantity,
               COALESCE(SUM(i.real_pay_amount), 0) AS sales_amount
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
    fun selectTrend(
        @Param("startTime") startTime: LocalDateTime,
        @Param("endTime") endTime: LocalDateTime
    ): List<AikucunSalesTrendRow>

    /**
     * 按档期活动汇总（仅统计 activity_id 非空的订单）。
     * 档期区间按所选区间内的首末订单时间推导；同名不同 ID 的活动分开统计。
     */
    @Select(
        """
        <script>
        SELECT o.activity_id AS activity_id,
               MAX(NULLIF(TRIM(o.activity_name), '')) AS activity_name,
               MIN(o.order_create_time) AS first_order_time,
               MAX(o.order_create_time) AS last_order_time,
               COUNT(DISTINCT o.order_no) AS order_count,
               COUNT(DISTINCT CASE WHEN o.buyer_id IS NOT NULL AND o.buyer_id != ''
                                   THEN o.buyer_id END) AS buyer_count,
               COUNT(DISTINCT COALESCE(NULLIF(i.item_code, ''), NULLIF(i.mer_style_no, ''),
                                       NULLIF(i.barcode, ''), i.goods_name)) AS product_count,
               COALESCE(SUM(i.sku_num), 0) AS quantity,
               COALESCE(SUM(i.real_pay_amount), 0) AS sales_amount,
               COALESCE(SUM(i.refund_amount), 0) AS refund_amount
        FROM aikucun_order_item i
        JOIN aikucun_order o ON o.order_no = i.order_no
        WHERE o.order_create_time >= #{startTime}
          AND o.order_create_time &lt; #{endTime}
          AND NOT ((o.status = 3 OR COALESCE(i.sku_order_status, 0) IN (6, 7))
                   AND COALESCE(i.cancel_reason, '') NOT LIKE '%退%')
          AND o.activity_id IS NOT NULL
          AND TRIM(o.activity_id) != ''
        GROUP BY o.activity_id
        ORDER BY sales_amount DESC
        </script>
        """
    )
    fun selectActivityRows(
        @Param("startTime") startTime: LocalDateTime,
        @Param("endTime") endTime: LocalDateTime
    ): List<AikucunSalesActivityRow>

    /**
     * 订单状态分布。
     *
     * 平台把售后退款订单也置为已取消（status=3），这里按商品行原因重新归类：
     * 售后退款订单单独返回 status=6，只有非退款原因的取消才计入已取消。
     */
    @Select(
        """
        <script>
        SELECT t.status AS status,
               COUNT(*) AS order_count,
               COALESCE(SUM(t.amount), 0) AS sales_amount
        FROM (
          SELECT o.order_no,
                 MAX(o.real_pay_amount) AS amount,
                 CASE
                   WHEN SUM(CASE WHEN COALESCE(i.sku_order_status, 0) IN (6, 7)
                                   AND COALESCE(i.cancel_reason, '') LIKE '%退%' THEN 1 ELSE 0 END) > 0 THEN 6
                   WHEN SUM(CASE WHEN (o.status = 3 OR COALESCE(i.sku_order_status, 0) IN (6, 7))
                                   AND COALESCE(i.cancel_reason, '') NOT LIKE '%退%' THEN 1 ELSE 0 END) > 0 THEN 3
                   ELSE MAX(o.status)
                 END AS status
          FROM aikucun_order_item i
          JOIN aikucun_order o ON o.order_no = i.order_no
          WHERE o.order_create_time >= #{startTime}
            AND o.order_create_time &lt; #{endTime}
          GROUP BY o.order_no
        ) t
        GROUP BY t.status
        ORDER BY t.status
        </script>
        """
    )
    fun selectStatusDistribution(
        @Param("startTime") startTime: LocalDateTime,
        @Param("endTime") endTime: LocalDateTime
    ): List<AikucunSalesStatusRow>

    /** 按爱库存平台三级类目汇总（aikucun_product：itemCode 优先，款号兜底），full_name 为完整路径 */
    @Select(
        """
        <script>
        SELECT COALESCE(
                 NULLIF(TRIM(ap.category_name), ''),
                 NULLIF(TRIM(aps.category_name), ''),
                 '未匹配品类'
               ) AS dimension_name,
               MAX(COALESCE(
                 NULLIF(CONCAT_WS(' / ',
                   NULLIF(TRIM(ap.first_category_name), ''),
                   NULLIF(TRIM(ap.second_category_name), ''),
                   NULLIF(TRIM(ap.category_name), '')), ''),
                 NULLIF(TRIM(aps.category_path), ''),
                 '未匹配品类'
               )) AS full_name,
               COUNT(DISTINCT i.order_no) AS order_count,
               COALESCE(SUM(i.sku_num), 0) AS quantity,
               COALESCE(SUM(i.real_pay_amount), 0) AS sales_amount,
               COALESCE(SUM(i.refund_amount), 0) AS refund_amount
        FROM aikucun_order_item i
        JOIN aikucun_order o ON o.order_no = i.order_no
        LEFT JOIN aikucun_product ap
          ON ap.item_code COLLATE utf8mb4_0900_ai_ci = i.item_code
        LEFT JOIN (
          SELECT mer_style_no,
                 MAX(NULLIF(TRIM(category_name), '')) AS category_name,
                 MAX(TRIM(CONCAT_WS(' / ',
                   NULLIF(TRIM(first_category_name), ''),
                   NULLIF(TRIM(second_category_name), ''),
                   NULLIF(TRIM(category_name), '')))) AS category_path
          FROM aikucun_product
          WHERE mer_style_no IS NOT NULL AND mer_style_no != ''
          GROUP BY mer_style_no
        ) aps ON aps.mer_style_no COLLATE utf8mb4_0900_ai_ci = i.mer_style_no
        WHERE o.order_create_time >= #{startTime}
          AND o.order_create_time &lt; #{endTime}
          AND NOT ((o.status = 3 OR COALESCE(i.sku_order_status, 0) IN (6, 7))
                   AND COALESCE(i.cancel_reason, '') NOT LIKE '%退%')
        GROUP BY dimension_name
        ORDER BY sales_amount DESC
        </script>
        """
    )
    fun selectCategoryRows(
        @Param("startTime") startTime: LocalDateTime,
        @Param("endTime") endTime: LocalDateTime
    ): List<AikucunSalesDimensionRow>

    /** 按平台品牌汇总 */
    @Select(
        """
        <script>
        SELECT COALESCE(NULLIF(TRIM(i.brand_name), ''), '未知品牌') AS dimension_name,
               COUNT(DISTINCT i.order_no) AS order_count,
               COALESCE(SUM(i.sku_num), 0) AS quantity,
               COALESCE(SUM(i.real_pay_amount), 0) AS sales_amount,
               COALESCE(SUM(i.refund_amount), 0) AS refund_amount
        FROM aikucun_order_item i
        JOIN aikucun_order o ON o.order_no = i.order_no
        WHERE o.order_create_time >= #{startTime}
          AND o.order_create_time &lt; #{endTime}
          AND NOT ((o.status = 3 OR COALESCE(i.sku_order_status, 0) IN (6, 7))
                   AND COALESCE(i.cancel_reason, '') NOT LIKE '%退%')
        GROUP BY dimension_name
        ORDER BY sales_amount DESC
        </script>
        """
    )
    fun selectBrandRows(
        @Param("startTime") startTime: LocalDateTime,
        @Param("endTime") endTime: LocalDateTime
    ): List<AikucunSalesDimensionRow>

    /** 按省份汇总 */
    @Select(
        """
        <script>
        SELECT COALESCE(NULLIF(TRIM(o.receiver_province), ''), '未知省份') AS province,
               '' AS city,
               COUNT(DISTINCT o.order_no) AS order_count,
               COALESCE(SUM(i.sku_num), 0) AS quantity,
               COALESCE(SUM(i.real_pay_amount), 0) AS sales_amount,
               COALESCE(SUM(i.refund_amount), 0) AS refund_amount
        FROM aikucun_order_item i
        JOIN aikucun_order o ON o.order_no = i.order_no
        WHERE o.order_create_time >= #{startTime}
          AND o.order_create_time &lt; #{endTime}
          AND NOT ((o.status = 3 OR COALESCE(i.sku_order_status, 0) IN (6, 7))
                   AND COALESCE(i.cancel_reason, '') NOT LIKE '%退%')
        GROUP BY province
        ORDER BY sales_amount DESC
        </script>
        """
    )
    fun selectProvinceRows(
        @Param("startTime") startTime: LocalDateTime,
        @Param("endTime") endTime: LocalDateTime
    ): List<AikucunSalesRegionRow>

    /** 按省份 + 城市汇总 */
    @Select(
        """
        <script>
        SELECT COALESCE(NULLIF(TRIM(o.receiver_province), ''), '未知省份') AS province,
               COALESCE(NULLIF(TRIM(o.receiver_city), ''), '未知城市') AS city,
               COUNT(DISTINCT o.order_no) AS order_count,
               COALESCE(SUM(i.sku_num), 0) AS quantity,
               COALESCE(SUM(i.real_pay_amount), 0) AS sales_amount,
               COALESCE(SUM(i.refund_amount), 0) AS refund_amount
        FROM aikucun_order_item i
        JOIN aikucun_order o ON o.order_no = i.order_no
        WHERE o.order_create_time >= #{startTime}
          AND o.order_create_time &lt; #{endTime}
          AND NOT ((o.status = 3 OR COALESCE(i.sku_order_status, 0) IN (6, 7))
                   AND COALESCE(i.cancel_reason, '') NOT LIKE '%退%')
        GROUP BY province, city
        ORDER BY sales_amount DESC
        </script>
        """
    )
    fun selectCityRows(
        @Param("startTime") startTime: LocalDateTime,
        @Param("endTime") endTime: LocalDateTime
    ): List<AikucunSalesRegionRow>

    /** 单品（子订单商品行）按平台商品编码/货号/条码汇总 */
    @Select(
        """
        <script>
        SELECT COALESCE(NULLIF(TRIM(i.item_code), ''), NULLIF(TRIM(i.mer_style_no), ''),
                        NULLIF(TRIM(i.barcode), ''), i.goods_name) AS spu_key,
               MAX(i.goods_name) AS goods_name,
               MAX(i.item_code) AS item_code,
               MAX(i.mer_style_no) AS mer_style_no,
               MAX(i.barcode) AS barcode,
               MAX(i.brand_name) AS brand_name,
               MAX(COALESCE(
                 NULLIF(TRIM(ap.category_name), ''),
                 NULLIF(TRIM(aps.category_name), '')
               )) AS category,
               MAX(COALESCE(
                 NULLIF(CONCAT_WS(' / ',
                   NULLIF(TRIM(ap.first_category_name), ''),
                   NULLIF(TRIM(ap.second_category_name), ''),
                   NULLIF(TRIM(ap.category_name), '')), ''),
                 NULLIF(TRIM(aps.category_path), '')
               )) AS category_path,
               MAX(i.goods_image) AS goods_image,
               COUNT(DISTINCT i.order_no) AS order_count,
               COALESCE(SUM(i.sku_num), 0) AS quantity,
               COALESCE(SUM(i.real_pay_amount), 0) AS sales_amount,
               COALESCE(SUM(i.refund_amount), 0) AS refund_amount
        FROM aikucun_order_item i
        JOIN aikucun_order o ON o.order_no = i.order_no
        LEFT JOIN aikucun_product ap
          ON ap.item_code COLLATE utf8mb4_0900_ai_ci = i.item_code
        LEFT JOIN (
          SELECT mer_style_no,
                 MAX(NULLIF(TRIM(category_name), '')) AS category_name,
                 MAX(TRIM(CONCAT_WS(' / ',
                   NULLIF(TRIM(first_category_name), ''),
                   NULLIF(TRIM(second_category_name), ''),
                   NULLIF(TRIM(category_name), '')))) AS category_path
          FROM aikucun_product
          WHERE mer_style_no IS NOT NULL AND mer_style_no != ''
          GROUP BY mer_style_no
        ) aps ON aps.mer_style_no COLLATE utf8mb4_0900_ai_ci = i.mer_style_no
        WHERE o.order_create_time >= #{startTime}
          AND o.order_create_time &lt; #{endTime}
          AND NOT ((o.status = 3 OR COALESCE(i.sku_order_status, 0) IN (6, 7))
                   AND COALESCE(i.cancel_reason, '') NOT LIKE '%退%')
        <if test="keyword != null and keyword != ''">
          AND (i.goods_name LIKE CONCAT('%', #{keyword}, '%')
               OR i.mer_style_no LIKE CONCAT('%', #{keyword}, '%')
               OR i.item_code LIKE CONCAT('%', #{keyword}, '%')
               OR i.barcode LIKE CONCAT('%', #{keyword}, '%'))
        </if>
        <if test="styleNos != null and styleNos.size() > 0">
          AND i.mer_style_no IN
          <foreach collection="styleNos" item="sn" open="(" separator="," close=")">#{sn}</foreach>
        </if>
        <if test="itemCodes != null and itemCodes.size() > 0">
          AND i.item_code IN
          <foreach collection="itemCodes" item="ic" open="(" separator="," close=")">#{ic}</foreach>
        </if>
        <if test="categoryPaths != null and categoryPaths.size() > 0">
          AND COALESCE(
                NULLIF(CONCAT_WS(' / ',
                  NULLIF(TRIM(ap.first_category_name), ''),
                  NULLIF(TRIM(ap.second_category_name), ''),
                  NULLIF(TRIM(ap.category_name), '')), ''),
                NULLIF(TRIM(aps.category_path), '')
              ) IN
              <foreach collection="categoryPaths" item="catPath" open="(" separator="," close=")">
                #{catPath}
              </foreach>
        </if>
        GROUP BY spu_key
        ORDER BY CASE #{sortBy}
                   WHEN 'quantity' THEN SUM(i.sku_num)
                   WHEN 'orderCount' THEN COUNT(DISTINCT i.order_no)
                   ELSE SUM(i.real_pay_amount)
                 END DESC, SUM(i.real_pay_amount) DESC
        LIMIT #{offset}, #{pageSize}
        </script>
        """
    )
    fun selectProductRows(
        @Param("startTime") startTime: LocalDateTime,
        @Param("endTime") endTime: LocalDateTime,
        @Param("keyword") keyword: String?,
        @Param("categoryPaths") categoryPaths: List<String>?,
        @Param("styleNos") styleNos: List<String>?,
        @Param("itemCodes") itemCodes: List<String>?,
        @Param("sortBy") sortBy: String,
        @Param("offset") offset: Long,
        @Param("pageSize") pageSize: Long
    ): List<AikucunSalesProductRow>

    @Select(
        """
        <script>
        SELECT COUNT(*) AS total FROM (
          SELECT 1
          FROM aikucun_order_item i
          JOIN aikucun_order o ON o.order_no = i.order_no
          <if test="categoryPaths != null and categoryPaths.size() > 0">
          LEFT JOIN aikucun_product ap
            ON ap.item_code COLLATE utf8mb4_0900_ai_ci = i.item_code
          LEFT JOIN (
            SELECT mer_style_no,
                   MAX(TRIM(CONCAT_WS(' / ',
                     NULLIF(TRIM(first_category_name), ''),
                     NULLIF(TRIM(second_category_name), ''),
                     NULLIF(TRIM(category_name), '')))) AS category_path
            FROM aikucun_product
            WHERE mer_style_no IS NOT NULL AND mer_style_no != ''
            GROUP BY mer_style_no
          ) aps ON aps.mer_style_no COLLATE utf8mb4_0900_ai_ci = i.mer_style_no
          </if>
          WHERE o.order_create_time >= #{startTime}
            AND o.order_create_time &lt; #{endTime}
            AND NOT ((o.status = 3 OR COALESCE(i.sku_order_status, 0) IN (6, 7))
                     AND COALESCE(i.cancel_reason, '') NOT LIKE '%退%')
          <if test="keyword != null and keyword != ''">
            AND (i.goods_name LIKE CONCAT('%', #{keyword}, '%')
                 OR i.mer_style_no LIKE CONCAT('%', #{keyword}, '%')
                 OR i.item_code LIKE CONCAT('%', #{keyword}, '%')
                 OR i.barcode LIKE CONCAT('%', #{keyword}, '%'))
          </if>
          <if test="styleNos != null and styleNos.size() > 0">
            AND i.mer_style_no IN
            <foreach collection="styleNos" item="sn" open="(" separator="," close=")">#{sn}</foreach>
          </if>
          <if test="itemCodes != null and itemCodes.size() > 0">
            AND i.item_code IN
            <foreach collection="itemCodes" item="ic" open="(" separator="," close=")">#{ic}</foreach>
          </if>
          <if test="categoryPaths != null and categoryPaths.size() > 0">
            AND COALESCE(
                  NULLIF(CONCAT_WS(' / ',
                    NULLIF(TRIM(ap.first_category_name), ''),
                    NULLIF(TRIM(ap.second_category_name), ''),
                    NULLIF(TRIM(ap.category_name), '')), ''),
                  NULLIF(TRIM(aps.category_path), '')
                ) IN
                <foreach collection="categoryPaths" item="catPath" open="(" separator="," close=")">
                  #{catPath}
                </foreach>
          </if>
          GROUP BY COALESCE(NULLIF(TRIM(i.item_code), ''), NULLIF(TRIM(i.mer_style_no), ''),
                            NULLIF(TRIM(i.barcode), ''), i.goods_name)
        ) t
        </script>
        """
    )
    fun countProducts(
        @Param("startTime") startTime: LocalDateTime,
        @Param("endTime") endTime: LocalDateTime,
        @Param("keyword") keyword: String?,
        @Param("categoryPaths") categoryPaths: List<String>?,
        @Param("styleNos") styleNos: List<String>?,
        @Param("itemCodes") itemCodes: List<String>?
    ): Long

    /** 单品分析类目筛选选项：区间内有销售的类目完整路径（与单品列表的 category_path 口径一致） */
    @Select(
        """
        <script>
        SELECT SUBSTRING_INDEX(t.category_path, ' / ', -1) AS name,
               t.category_path AS path,
               t.product_count AS product_count
        FROM (
          SELECT COALESCE(
                   NULLIF(CONCAT_WS(' / ',
                     NULLIF(TRIM(ap.first_category_name), ''),
                     NULLIF(TRIM(ap.second_category_name), ''),
                     NULLIF(TRIM(ap.category_name), '')), ''),
                   NULLIF(TRIM(aps.category_path), '')
                 ) AS category_path,
                 COUNT(DISTINCT COALESCE(NULLIF(TRIM(i.item_code), ''),
                                        NULLIF(TRIM(i.mer_style_no), ''),
                                        NULLIF(TRIM(i.barcode), ''), i.goods_name)) AS product_count
          FROM aikucun_order_item i
          JOIN aikucun_order o ON o.order_no = i.order_no
          LEFT JOIN aikucun_product ap
            ON ap.item_code COLLATE utf8mb4_0900_ai_ci = i.item_code
          LEFT JOIN (
            SELECT mer_style_no,
                   MAX(TRIM(CONCAT_WS(' / ',
                     NULLIF(TRIM(first_category_name), ''),
                     NULLIF(TRIM(second_category_name), ''),
                     NULLIF(TRIM(category_name), '')))) AS category_path
            FROM aikucun_product
            WHERE mer_style_no IS NOT NULL AND mer_style_no != ''
            GROUP BY mer_style_no
          ) aps ON aps.mer_style_no COLLATE utf8mb4_0900_ai_ci = i.mer_style_no
          WHERE o.order_create_time >= #{startTime}
            AND o.order_create_time &lt; #{endTime}
            AND NOT ((o.status = 3 OR COALESCE(i.sku_order_status, 0) IN (6, 7))
                     AND COALESCE(i.cancel_reason, '') NOT LIKE '%退%')
          GROUP BY 1
        ) t
        WHERE t.category_path IS NOT NULL AND t.category_path != ''
        ORDER BY t.product_count DESC, t.category_path
        </script>
        """
    )
    fun selectCategoryOptions(
        @Param("startTime") startTime: LocalDateTime,
        @Param("endTime") endTime: LocalDateTime
    ): List<AikucunSalesCategoryOptionRow>
}
