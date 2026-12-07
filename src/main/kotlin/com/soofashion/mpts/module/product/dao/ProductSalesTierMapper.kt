package com.soofashion.mpts.module.product.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.product.entity.ProductSalesTierEntity
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import java.time.LocalDateTime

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
