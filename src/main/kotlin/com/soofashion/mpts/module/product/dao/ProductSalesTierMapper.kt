package com.soofashion.mpts.module.product.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.product.entity.ProductSalesTierEntity
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import java.time.LocalDate
import java.time.LocalDateTime

/** 款号最早一次唯品会首次上架日期 */
data class OsnFirstShelfRow(
    var osn: String = "",
    var firstDate: LocalDate? = null
)

/**
 * 商品销售分层（product_sales_tier）读写。
 */
@Mapper
interface ProductSalesTierMapper : BaseMapper<ProductSalesTierEntity> {

    /** 上次计算时间（无结果时返回 null） */
    @Select("SELECT MAX(calc_at) FROM product_sales_tier")
    fun selectLastCalcAt(): LocalDateTime?

    /** 已计算分层结果的款数 */
    @Select("SELECT COUNT(*) FROM product_sales_tier")
    fun selectTotal(): Int

    /**
     * 款号最早一次唯品会首次上架日期：product.msn 联 compass_msn_shelf。
     * 没有首次上架记录的款不返回，即不参与销售分层计算。
     * 两表 msn 排序规则不同（product 为 0900_ai_ci），显式指定避免 Illegal mix of collations。
     */
    @Select(
        """
        <script>
        SELECT p.osn AS osn,
               DATE(MIN(sh.first_shelf_time)) AS first_date
        FROM product p
        JOIN compass_msn_shelf sh ON sh.msn = p.msn COLLATE utf8mb4_0900_ai_ci
        WHERE p.osn IN
        <foreach collection="osns" item="osn" open="(" separator="," close=")">#{osn}</foreach>
          AND p.msn IS NOT NULL AND p.msn &lt;&gt; ''
        GROUP BY p.osn
        </script>
        """
    )
    fun selectFirstShelfDatesByOsns(@Param("osns") osns: List<String>): List<OsnFirstShelfRow>

    /**
     * 批量写入分层结果：按 osn 唯一键 upsert，重复执行不会产生重复行。
     */
    @Insert(
        """
        <script>
        INSERT INTO product_sales_tier (osn, tier, tags, sales_qty_7d, sales_qty_30d, daily_sales, season, calc_at)
        VALUES
        <foreach collection="rows" item="r" separator=",">
            (#{r.osn}, #{r.tier}, #{r.tags}, #{r.salesQty7d}, #{r.salesQty30d}, #{r.dailySales}, #{r.season}, #{r.calcAt})
        </foreach>
        ON DUPLICATE KEY UPDATE
            tier = VALUES(tier),
            tags = VALUES(tags),
            sales_qty_7d = VALUES(sales_qty_7d),
            sales_qty_30d = VALUES(sales_qty_30d),
            daily_sales = VALUES(daily_sales),
            season = VALUES(season),
            calc_at = VALUES(calc_at)
        </script>
        """
    )
    fun upsertBatch(@Param("rows") rows: List<ProductSalesTierEntity>): Int
}
