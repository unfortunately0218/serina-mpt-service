package com.soofashion.mpts.module.inventory.dao

import com.soofashion.mpts.module.inventory.dto.BarcodeStockRow
import com.soofashion.mpts.module.inventory.dto.BoxStockRow
import com.soofashion.mpts.module.inventory.dto.BranchStockRow
import com.soofashion.mpts.module.inventory.dto.JstBarcodeSalesRow
import com.soofashion.mpts.module.inventory.dto.MsnSupplierRow
import com.soofashion.mpts.module.inventory.dto.MsnOsnRow
import com.soofashion.mpts.module.inventory.dto.MsnSalesRow
import com.soofashion.mpts.module.inventory.dto.ProductBarcodeRow
import com.soofashion.mpts.module.inventory.dto.ProductLeadTimeRow
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import java.time.LocalDateTime

/**
 * 断货预估：聚水潭有效订单 + 箱库存（主仓/进货仓）+ 云仓库存的跨表只读查询。
 */
@Mapper
interface StockoutForecastMapper {

    /** 聚水潭订单最新下单时间，作为销量窗口截止日 */
    @Select("SELECT MAX(order_time) FROM jst_order WHERE order_time IS NOT NULL")
    fun selectMaxOrderTime(): LocalDateTime?

    /** 全部货号（只用索引列，供条码最长前缀匹配，避免宽表 GROUP BY） */
    @Select(
        """
        SELECT DISTINCT msn
        FROM compass_sku_sales
        WHERE msn IS NOT NULL AND msn <> '' AND CHAR_LENGTH(msn) >= 6
        """
    )
    fun selectDistinctMsns(): List<String>

    /** 商品主数据与 SKU 上的货号字典，补充罗盘目录未覆盖的新货号 */
    @Select(
        """
        SELECT DISTINCT msn FROM product
        WHERE msn IS NOT NULL AND msn <> '' AND CHAR_LENGTH(msn) >= 6
        UNION
        SELECT DISTINCT msn FROM product_sku
        WHERE msn IS NOT NULL AND msn <> '' AND CHAR_LENGTH(msn) >= 6
        """
    )
    fun selectProductMsns(): List<String>

    /** 指定款号下的货号归属，走 osn 索引，仅用于库存按款汇总 */
    @Select(
        """
        <script>
        SELECT DISTINCT msn AS msn, osn AS osn
        FROM compass_sku_sales
        WHERE msn IS NOT NULL AND msn &lt;&gt; '' AND CHAR_LENGTH(msn) &gt;= 6
          AND osn IN
          <foreach collection="osns" item="osn" open="(" separator="," close=")">#{osn}</foreach>
        </script>
        """
    )
    fun selectMsnOsnByOsns(@Param("osns") osns: List<String>): List<MsnOsnRow>

    /**
     * 聚水潭有效订单窗口内按条码 + 平台站电商铺汇总。
     * 排除取消、被拆分、被合并、异常、待付款，保留已发货/发货中/已付款待审核。
     * platform / shop_name 用于列表上的销量明细下钻（唯品会、爱库存只按平台展示）。
     */
    @Select(
        """
        SELECT product_code AS barcode,
               COALESCE(MAX(osn), '') AS osn,
               COALESCE(MAX(NULLIF(product_name, '')), '') AS product_name,
               COALESCE(platform_site, '其他平台') AS platform,
               COALESCE(shop_name, '') AS shop_name,
               COALESCE(SUM(quantity), 0) AS sales_qty
        FROM jst_order
        WHERE order_time >= #{startTime} AND order_time < #{endTime}
          AND product_code IS NOT NULL AND product_code <> ''
          AND status IN ('已发货', '发货中', '已付款待审核')
        GROUP BY product_code, COALESCE(platform_site, '其他平台'), COALESCE(shop_name, '')
        HAVING SUM(quantity) > 0
        """
    )
    fun selectOrderSalesByBarcode(
        @Param("startTime") startTime: LocalDateTime,
        @Param("endTime") endTime: LocalDateTime
    ): List<JstBarcodeSalesRow>

    /** 订单条码对应的货号/款号主数据，用于条码到货号归属 */
    @Select(
        """
        SELECT barcode, msn, osn, COALESCE(size, '') AS size FROM product_sku
        WHERE barcode IS NOT NULL AND barcode <> '' AND msn IS NOT NULL AND msn <> ''
        """
    )
    fun selectSkuMappings(): List<ProductBarcodeRow>

    /** 商品主数据按商品编码提供条码映射（部分商品编码即条码） */
    @Select(
        """
        SELECT product_code AS barcode, msn, osn, name AS product_name
        FROM product
        WHERE product_code IS NOT NULL AND product_code <> ''
        """
    )
    fun selectProductMappings(): List<ProductBarcodeRow>

    /** 指定货号的主数据（图片/品类），仅用于展示，不取销量 */
    @Select(
        """
        <script>
        SELECT msn AS msn,
               COALESCE(MAX(osn), '') AS osn,
               COALESCE(MAX(NULLIF(product_name, '')), '') AS product_name,
               MAX(image_url) AS image_url,
               COALESCE(MAX(NULLIF(category_name, '')), '未分类') AS category_name,
               0 AS sales_qty
        FROM compass_sku_sales
        WHERE msn IN
        <foreach collection="msns" item="msn" open="(" separator="," close=")">#{msn}</foreach>
        GROUP BY msn
        </script>
        """
    )
    fun selectMsnMeta(@Param("msns") msns: List<String>): List<MsnSalesRow>

    /** 唯品会前缀配置中的分仓名称，用于断货预估分仓筛选 */
    @Select(
        """
        SELECT DISTINCT warehouse_name
        FROM warehouse_prefix_config
        WHERE warehouse_name IS NOT NULL AND warehouse_name <> ''
        ORDER BY warehouse_name
        """
    )
    fun selectVipWarehouses(): List<String>

    /** 货号维度的商品资料供应商（首页看板供应商维度，读取按款号展开后的映射表） */
    @Select(
        """
        SELECT msn AS msn, COALESCE(supplier, '') AS supplier
        FROM compass_msn_supplier
        """
    )
    fun selectMsnSuppliers(): List<MsnSupplierRow>

    /** 商品款维度货期（天），断货预估按款判断即将断货 */    @Select(
        """
        SELECT osn, lead_time_days AS leadTimeDays
        FROM product
        WHERE osn IS NOT NULL AND osn <> ''
        """
    )
    fun selectProductLeadTimes(): List<ProductLeadTimeRow>

    /**
     * 主仓在库条码（含主仓、主仓（线下款）等同名仓）。
     * 仅保留给历史查询使用，断货预估已改为唯品会前缀分仓。
     */
    @Select(
        """
        SELECT DISTINCT product_code AS barcode
        FROM warehouse_box_stock
        WHERE product_code IS NOT NULL AND product_code <> ''
          AND warehouse_name LIKE '%主仓%'
        """
    )
    fun selectMainBarcodes(): List<String>

    /**
     * 箱及仓位净库存：数量 - 批次预占数，负数按 0 处理。
     * filter=MAIN 只取主仓（不含天猫仓），PURCHASE 只取进货仓，
     * ALL 取主仓+进货仓（含天猫仓，排除次品仓/销退仓）。
     */
    @Select(
        """
        <script>
        SELECT product_code AS barcode,
               COALESCE(SUM(GREATEST(quantity - reserved_qty, 0)), 0) AS stock
        FROM warehouse_box_stock
        WHERE product_code IS NOT NULL AND product_code &lt;&gt; ''
        <choose>
          <when test="filter == 'MAIN'">AND warehouse_name LIKE '%主仓%' AND warehouse_name NOT LIKE '%天猫仓%'</when>
          <when test="filter == 'PURCHASE'">AND warehouse_name LIKE '%进货仓%'</when>
          <when test="filter == 'TMALL'">AND warehouse_name LIKE '%天猫仓%'</when>
          <otherwise>AND (warehouse_name LIKE '%主仓%' OR warehouse_name LIKE '%进货仓%')</otherwise>
        </choose>
        GROUP BY product_code
        </script>
        """
    )
    fun selectBoxStockByBarcode(@Param("filter") filter: String): List<BarcodeStockRow>

    /**
     * 主仓 + 进货仓 + 天猫仓净库存一次聚合：三个桶分开返回，避免多次全表扫描。
     * 主仓排除天猫仓（天猫仓主仓同时命中「主仓」）；数量 - 批次预占数，负数按 0 处理；
     * 次品仓、销退仓不计入。
     */
    @Select(
        """
        SELECT product_code AS barcode,
               COALESCE(SUM(CASE WHEN warehouse_name LIKE '%主仓%' AND warehouse_name NOT LIKE '%天猫仓%'
                   THEN GREATEST(quantity - reserved_qty, 0) ELSE 0 END), 0) AS mainStock,
               COALESCE(SUM(CASE WHEN warehouse_name LIKE '%进货仓%' AND warehouse_name NOT LIKE '%天猫仓%'
                   THEN GREATEST(quantity - reserved_qty, 0) ELSE 0 END), 0) AS purchaseStock,
               COALESCE(SUM(CASE WHEN warehouse_name LIKE '%天猫仓%'
                   THEN GREATEST(quantity - reserved_qty, 0) ELSE 0 END), 0) AS tmallStock
        FROM warehouse_box_stock
        WHERE product_code IS NOT NULL AND product_code <> ''
          AND (warehouse_name LIKE '%主仓%' OR warehouse_name LIKE '%进货仓%')
        GROUP BY product_code
        """
    )
    fun selectBoxStockByBarcodeBoth(): List<BoxStockRow>

    /** 云仓全国合计行；各城市分支是拆分明细，默认只取全国行避免重复相加 */
    @Select(
        """
        SELECT barcode AS barcode,
               COALESCE(SUM(CASE WHEN available_stock > 0 THEN available_stock ELSE 0 END), 0) AS stock
        FROM cloud_warehouse_stock
        WHERE barcode IS NOT NULL AND barcode <> '' AND branch_name = '全国'
        GROUP BY barcode
        """
    )
    fun selectCloudStockByBarcode(): List<BarcodeStockRow>

    /** 指定云仓分仓的可售库存 */
    @Select(
        """
        SELECT barcode AS barcode,
               COALESCE(SUM(CASE WHEN available_stock > 0 THEN available_stock ELSE 0 END), 0) AS stock
        FROM cloud_warehouse_stock
        WHERE barcode IS NOT NULL AND barcode <> '' AND branch_name = #{branch}
        GROUP BY barcode
        """
    )
    fun selectCloudStockByBranch(@Param("branch") branch: String): List<BarcodeStockRow>

    /** 云仓现有分仓名称，全国排在最前 */
    @Select(
        """
        SELECT DISTINCT branch_name FROM cloud_warehouse_stock
        WHERE branch_name IS NOT NULL AND branch_name <> ''
        ORDER BY CASE WHEN branch_name = '全国' THEN 0 ELSE 1 END, branch_name
        """
    )
    fun selectCloudBranches(): List<String>

    @Select(
        """
        SELECT COALESCE(SUM(GREATEST(quantity - reserved_qty, 0)), 0)
        FROM warehouse_box_stock WHERE warehouse_name LIKE '%主仓%'
        """
    )
    fun selectMainStockTotal(): Long

    @Select(
        """
        SELECT COALESCE(SUM(GREATEST(quantity - reserved_qty, 0)), 0)
        FROM warehouse_box_stock WHERE warehouse_name LIKE '%进货仓%'
          AND product_code IN (
              SELECT DISTINCT product_code FROM warehouse_box_stock WHERE warehouse_name LIKE '%主仓%'
          )
        """
    )
    fun selectPurchaseStockTotal(): Long

    @Select(
        """
        SELECT COALESCE(SUM(CASE WHEN available_stock > 0 THEN available_stock ELSE 0 END), 0)
        FROM cloud_warehouse_stock WHERE branch_name = '全国'
          AND barcode IN (
              SELECT DISTINCT product_code FROM warehouse_box_stock WHERE warehouse_name LIKE '%主仓%'
          )
        """
    )
    fun selectCloudStockTotal(): Long

    @Select(
        """
        SELECT branch_name AS branch_name,
               COALESCE(SUM(CASE WHEN available_stock > 0 THEN available_stock ELSE 0 END), 0) AS stock
        FROM cloud_warehouse_stock
        WHERE branch_name IS NOT NULL AND branch_name <> '' AND branch_name <> '全国'
          AND barcode IN (
              SELECT DISTINCT product_code FROM warehouse_box_stock WHERE warehouse_name LIKE '%主仓%'
          )
        GROUP BY branch_name
        ORDER BY stock DESC
        """
    )
    fun selectCloudBranchStocks(): List<BranchStockRow>

    @Select("SELECT MAX(imported_at) FROM warehouse_box_stock")
    fun selectBoxImportedAt(): LocalDateTime?

    @Select("SELECT MAX(imported_at) FROM cloud_warehouse_stock")
    fun selectCloudImportedAt(): LocalDateTime?
}
