package com.soofashion.mpts.module.product.dao

import com.soofashion.mpts.module.product.dto.VipMsnIdRow
import com.soofashion.mpts.module.product.dto.VipPriceSalesRow
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import java.time.LocalDate

/**
 * 价格体系的近 7 天销售聚合（只读）
 *
 * 口径与商品列表一致：数据源 compass_sku_sales（罗盘货号粒度），
 * 窗口以罗盘最新统计日期为锚点往前 7 个统计日，不按今天推算，避免导入延迟导致窗口空。
 */
@Mapper
interface VipPriceSalesMapper {

    /** 罗盘最新统计日期（无数据时返回 null） */
    @Select("SELECT MAX(stat_date) FROM compass_sku_sales")
    fun selectLatestDate(): LocalDate?

    /** 窗口内按货号聚合销售量与销售额 */
    @Select(
        """
        SELECT msn,
               COALESCE(SUM(sales_qty), 0) AS sales_qty,
               COALESCE(SUM(sales_amount), 0) AS sales_amount
        FROM compass_sku_sales
        WHERE stat_date BETWEEN #{start} AND #{end}
        GROUP BY msn
        """
    )
    fun selectMsnSales(
        @Param("start") start: LocalDate,
        @Param("end") end: LocalDate
    ): List<VipPriceSalesRow>

    /**
     * 按货号取 MID（商品ID）、SPUID 与商品链接
     *
     * 只查当前页的货号（IN 少量货号走 idx_msn），避免对 200 万行整表聚合。
     * 同一货号重新上架会有多个商品ID，取最大（最新）的那个。
     */
    @Select(
        """
        <script>
        SELECT msn, MAX(product_id) AS mid, MAX(spu_id) AS spu, MAX(product_link) AS product_url
        FROM compass_sku_sales
        WHERE msn IN
        <foreach collection="msns" item="msn" open="(" separator="," close=")">#{msn}</foreach>
        GROUP BY msn
        </script>
        """
    )
    fun selectMsnProductIds(@Param("msns") msns: List<String>): List<VipMsnIdRow>
}
