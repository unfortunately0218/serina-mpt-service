package com.soofashion.mpts.module.ecommerce.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.ecommerce.dto.VipExternalCategoryRow
import com.soofashion.mpts.module.ecommerce.dto.VipExternalChannelRow
import com.soofashion.mpts.module.ecommerce.dto.VipExternalChannelDailyRow
import com.soofashion.mpts.module.ecommerce.dto.VipExternalDailyRow
import com.soofashion.mpts.module.ecommerce.dto.VipExternalMsnRow
import com.soofashion.mpts.module.ecommerce.dto.VipExternalRejectMsnRow
import com.soofashion.mpts.module.ecommerce.entity.VipExternalSalesEntity
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import java.time.LocalDate
import java.time.LocalDateTime

@Mapper
interface VipExternalSalesMapper : BaseMapper<VipExternalSalesEntity> {

    /**
     * 批量 upsert：同一「日期 + 渠道 + 商品ID」覆盖当日快照，保留跨天明细。
     */
    @Insert(
        """
        <script>
        INSERT INTO vip_external_sales_detail
          (row_key, stat_date, channel_name, product_id, msn, product_name, category_id, category_name,
           sales_amount, sales_qty, customer_count, net_sales_amount, net_sales_qty,
           return_qty, reject_qty, reject_return_qty, return_amount, reject_amount, reject_return_amount,
           return_rate, reject_rate, reject_return_rate, product_link, batch_no, imported_at, imported_by)
        VALUES
        <foreach collection="list" item="r" separator=",">
          (#{r.rowKey},#{r.statDate},#{r.channelName},#{r.productId},#{r.msn},#{r.productName},#{r.categoryId},#{r.categoryName},
           #{r.salesAmount},#{r.salesQty},#{r.customerCount},#{r.netSalesAmount},#{r.netSalesQty},
           #{r.returnQty},#{r.rejectQty},#{r.rejectReturnQty},#{r.returnAmount},#{r.rejectAmount},#{r.rejectReturnAmount},
           #{r.returnRate},#{r.rejectRate},#{r.rejectReturnRate},#{r.productLink},#{r.batchNo},#{r.importedAt},#{r.importedBy})
        </foreach>
        ON DUPLICATE KEY UPDATE
          msn = VALUES(msn),
          product_name = VALUES(product_name),
          category_id = VALUES(category_id),
          category_name = VALUES(category_name),
          sales_amount = VALUES(sales_amount),
          sales_qty = VALUES(sales_qty),
          customer_count = VALUES(customer_count),
          net_sales_amount = VALUES(net_sales_amount),
          net_sales_qty = VALUES(net_sales_qty),
          return_qty = VALUES(return_qty),
          reject_qty = VALUES(reject_qty),
          reject_return_qty = VALUES(reject_return_qty),
          return_amount = VALUES(return_amount),
          reject_amount = VALUES(reject_amount),
          reject_return_amount = VALUES(reject_return_amount),
          return_rate = VALUES(return_rate),
          reject_rate = VALUES(reject_rate),
          reject_return_rate = VALUES(reject_return_rate),
          product_link = VALUES(product_link),
          batch_no = VALUES(batch_no),
          imported_at = VALUES(imported_at),
          imported_by = VALUES(imported_by),
          updated_at = CURRENT_TIMESTAMP
        </script>
        """
    )
    fun batchUpsert(@Param("list") list: List<VipExternalSalesEntity>): Int

    @Select(
        """
        <script>
        SELECT row_key FROM vip_external_sales_detail
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
        </script>
        """
    )
    fun selectRowKeysBetween(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate
    ): List<String>

    @Select(
        """
        SELECT stat_date AS statDate,
               COALESCE(SUM(sales_amount), 0) AS salesAmount,
               COALESCE(SUM(sales_qty), 0) AS salesQty,
               COALESCE(SUM(customer_count), 0) AS customerCount,
               COUNT(DISTINCT msn) AS activeMsns,
               COALESCE(SUM(net_sales_amount), 0) AS netSalesAmount,
               COALESCE(SUM(return_qty), 0) AS returnQty,
               COALESCE(SUM(reject_qty), 0) AS rejectQty,
               COALESCE(SUM(reject_amount), 0) AS rejectAmount
        FROM vip_external_sales_detail
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
        GROUP BY stat_date
        ORDER BY stat_date
        """
    )
    fun selectDailyTotals(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate
    ): List<VipExternalDailyRow>

    @Select(
        """
        SELECT channel_name AS channelName,
               COALESCE(SUM(sales_amount), 0) AS salesAmount,
               COALESCE(SUM(sales_qty), 0) AS salesQty,
               COALESCE(SUM(customer_count), 0) AS customerCount,
               COUNT(DISTINCT msn) AS activeMsns
        FROM vip_external_sales_detail
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
        GROUP BY channel_name
        ORDER BY salesAmount DESC
        """
    )
    fun selectChannelTotals(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate
    ): List<VipExternalChannelRow>

    @Select(
        """
        SELECT channel_name AS channelName,
               stat_date AS statDate,
               COALESCE(SUM(sales_amount), 0) AS salesAmount,
               COALESCE(SUM(sales_qty), 0) AS salesQty
        FROM vip_external_sales_detail
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
          AND channel_name IS NOT NULL AND TRIM(channel_name) <> ''
        GROUP BY channel_name, stat_date
        ORDER BY stat_date, salesAmount DESC
        """
    )
    fun selectChannelDaily(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate
    ): List<VipExternalChannelDailyRow>

    @Select(
        """
        SELECT msn AS msn,
               MAX(product_name) AS productName,
               MAX(category_name) AS categoryName,
               MAX(product_link) AS productLink,
               COALESCE(SUM(sales_amount), 0) AS salesAmount,
               COALESCE(SUM(sales_qty), 0) AS salesQty,
               COALESCE(SUM(customer_count), 0) AS customerCount
        FROM vip_external_sales_detail
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
        GROUP BY msn
        ORDER BY salesAmount DESC
        LIMIT #{limit}
        """
    )
    fun selectTopMsns(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("limit") limit: Int
    ): List<VipExternalMsnRow>

    @Select(
        """
        SELECT COALESCE(NULLIF(TRIM(category_name), ''), '未分类') AS categoryName,
               COALESCE(SUM(sales_amount), 0) AS salesAmount,
               COALESCE(SUM(sales_qty), 0) AS salesQty,
               COUNT(DISTINCT msn) AS activeMsns
        FROM vip_external_sales_detail
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
        GROUP BY categoryName
        ORDER BY salesAmount DESC
        LIMIT #{limit}
        """
    )
    fun selectCategoryTotals(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("limit") limit: Int
    ): List<VipExternalCategoryRow>

    /** 有站外销售数据的最近统计日期 */
    @Select("SELECT DISTINCT stat_date FROM vip_external_sales_detail ORDER BY stat_date DESC LIMIT #{limit}")
    fun selectRecentStatDates(@Param("limit") limit: Int): List<LocalDate>

    /** 指定日期之前最近一个有站外数据的日期 */
    @Select("SELECT MAX(stat_date) FROM vip_external_sales_detail WHERE stat_date < #{date}")
    fun selectPreviousStatDate(@Param("date") date: LocalDate): LocalDate?

    @Select(
        """
        SELECT msn AS msn,
               MAX(product_name) AS productName,
               MAX(category_name) AS categoryName,
               MAX(product_link) AS productLink,
               COALESCE(SUM(sales_amount), 0) AS salesAmount,
               COALESCE(SUM(sales_qty), 0) AS salesQty,
               COALESCE(SUM(reject_qty), 0) AS rejectQty,
               COALESCE(SUM(reject_amount), 0) AS rejectAmount
        FROM vip_external_sales_detail
        WHERE stat_date BETWEEN #{startDate} AND #{endDate}
          AND reject_qty > 0
        GROUP BY msn
        ORDER BY rejectQty DESC, rejectAmount DESC
        LIMIT #{limit}
        """
    )
    fun selectRejectMsns(
        @Param("startDate") startDate: LocalDate,
        @Param("endDate") endDate: LocalDate,
        @Param("limit") limit: Int
    ): List<VipExternalRejectMsnRow>

    @Select("SELECT MAX(imported_at) FROM vip_external_sales_detail")
    fun selectMaxImportedAt(): LocalDateTime?

    @Select("SELECT MIN(stat_date) FROM vip_external_sales_detail")
    fun selectMinStatDate(): LocalDate?

    @Select("SELECT MAX(stat_date) FROM vip_external_sales_detail")
    fun selectMaxStatDate(): LocalDate?

    /** 可筛选的渠道列表 */
    @Select(
        """
        SELECT DISTINCT channel_name FROM vip_external_sales_detail
        WHERE channel_name IS NOT NULL AND TRIM(channel_name) <> ''
        ORDER BY channel_name
        """
    )
    fun selectChannelNames(): List<String>
}
