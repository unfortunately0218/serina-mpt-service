package com.soofashion.mpts.module.ecommerce.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.ecommerce.entity.PddDailySalesEntity
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Update
import java.math.BigDecimal

@Mapper
interface PddDailySalesMapper : BaseMapper<PddDailySalesEntity> {

    /** 日报表快捷编辑：只改销售额，保留导入的其他指标 */
    @Update("UPDATE pdd_daily_sales SET sales_amount = #{salesAmount} WHERE id = #{id}")
    fun updateSalesAmount(@Param("id") id: Long, @Param("salesAmount") salesAmount: BigDecimal): Int

    /** 按业务唯一键批量 upsert（存在则更新全部维度，不存在则新增） */
    @Insert("""
<script>
        INSERT INTO pdd_daily_sales
        (stat_date, net_visitors, sales_amount, order_count, buyer_count, visitors, favorite_count, favorite_rate, uv_value, supplement_amount, refund_amount, avg_order_value, total_cost, total_deal, deal_ratio, output_ratio, pay_conversion_rate, deal_conversion_rate, net_income, refund_rate, refund_orders, rough_ship_orders, supplement_qty, sales_qty, conversion_rate)
        VALUES
        <foreach collection="list" item="it" separator=",">
            (#{it.statDate}, #{it.netVisitors}, #{it.salesAmount}, #{it.orderCount}, #{it.buyerCount}, #{it.visitors}, #{it.favoriteCount}, #{it.favoriteRate}, #{it.uvValue}, #{it.supplementAmount}, #{it.refundAmount}, #{it.avgOrderValue}, #{it.totalCost}, #{it.totalDeal}, #{it.dealRatio}, #{it.outputRatio}, #{it.payConversionRate}, #{it.dealConversionRate}, #{it.netIncome}, #{it.refundRate}, #{it.refundOrders}, #{it.roughShipOrders}, #{it.supplementQty}, #{it.salesQty}, #{it.conversionRate})
        </foreach>
        ON DUPLICATE KEY UPDATE
        net_visitors = VALUES(net_visitors),
        sales_amount = VALUES(sales_amount),
        order_count = VALUES(order_count),
        buyer_count = VALUES(buyer_count),
        visitors = VALUES(visitors),
        favorite_count = VALUES(favorite_count),
        favorite_rate = VALUES(favorite_rate),
        uv_value = VALUES(uv_value),
        supplement_amount = VALUES(supplement_amount),
        refund_amount = VALUES(refund_amount),
        avg_order_value = VALUES(avg_order_value),
        total_cost = VALUES(total_cost),
        total_deal = VALUES(total_deal),
        deal_ratio = VALUES(deal_ratio),
        output_ratio = VALUES(output_ratio),
        pay_conversion_rate = VALUES(pay_conversion_rate),
        deal_conversion_rate = VALUES(deal_conversion_rate),
        net_income = VALUES(net_income),
        refund_rate = VALUES(refund_rate),
        refund_orders = VALUES(refund_orders),
        rough_ship_orders = VALUES(rough_ship_orders),
        supplement_qty = VALUES(supplement_qty),
        sales_qty = VALUES(sales_qty),
        conversion_rate = VALUES(conversion_rate)
</script>
""")
    fun batchUpsert(@Param("list") list: List<PddDailySalesEntity>): Int

    /** 按主键覆盖更新全部维度（允许把指标改回空值） */
    @Update("""
<script>
        UPDATE pdd_daily_sales
        SET stat_date = #{statDate},
            net_visitors = #{netVisitors},
            sales_amount = #{salesAmount},
            order_count = #{orderCount},
            buyer_count = #{buyerCount},
            visitors = #{visitors},
            favorite_count = #{favoriteCount},
            favorite_rate = #{favoriteRate},
            uv_value = #{uvValue},
            supplement_amount = #{supplementAmount},
            refund_amount = #{refundAmount},
            avg_order_value = #{avgOrderValue},
            total_cost = #{totalCost},
            total_deal = #{totalDeal},
            deal_ratio = #{dealRatio},
            output_ratio = #{outputRatio},
            pay_conversion_rate = #{payConversionRate},
            deal_conversion_rate = #{dealConversionRate},
            net_income = #{netIncome},
            refund_rate = #{refundRate},
            refund_orders = #{refundOrders},
            rough_ship_orders = #{roughShipOrders},
            supplement_qty = #{supplementQty},
            sales_qty = #{salesQty},
            conversion_rate = #{conversionRate},
            updated_at = NOW()
        WHERE id = #{id}
</script>
""")
    fun updateAll(entity: PddDailySalesEntity): Int
}
