package com.soofashion.mpts.module.product.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.inventory.dto.BarcodeStockRow
import com.soofashion.mpts.module.product.entity.ProductSkuEntity
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select

@Mapper
interface ProductSkuMapper : BaseMapper<ProductSkuEntity> {

    /**
     * 商品库存口径：箱及仓位库存的主仓 + 进货仓 + 天猫仓，按条码分别汇总净库存（数量 - 批次预占）。
     * 主仓排除天猫仓（天猫仓主仓同时命中「主仓」），避免重复计入；次品仓、销退仓不计入。
     */
    @Select(
        """
        <script>
        SELECT product_code AS barcode,
               COALESCE(SUM(CASE WHEN warehouse_name LIKE '%主仓%' AND warehouse_name NOT LIKE '%天猫仓%'
                   THEN GREATEST(quantity - reserved_qty, 0) ELSE 0 END), 0) AS main_stock,
               COALESCE(SUM(CASE WHEN warehouse_name LIKE '%进货仓%' AND warehouse_name NOT LIKE '%天猫仓%'
                   THEN GREATEST(quantity - reserved_qty, 0) ELSE 0 END), 0) AS purchase_stock,
               COALESCE(SUM(CASE WHEN warehouse_name LIKE '%天猫仓%'
                   THEN GREATEST(quantity - reserved_qty, 0) ELSE 0 END), 0) AS tmall_stock
        FROM warehouse_box_stock
        WHERE product_code IN
        <foreach collection="barcodes" item="barcode" open="(" separator="," close=")">#{barcode}</foreach>
          AND (warehouse_name LIKE '%主仓%' OR warehouse_name LIKE '%进货仓%')
        GROUP BY product_code
        </script>
        """
    )
    fun selectBoxStockBreakdownByBarcodes(@Param("barcodes") barcodes: List<String>): List<BarcodeBoxStockRow>

    /** 云仓可售库存；来源系统 -1 特殊值按 0 处理 */
    @Select(
        """
        <script>
        SELECT barcode AS barcode,
               COALESCE(SUM(CASE WHEN available_stock > 0 THEN available_stock ELSE 0 END), 0) AS stock
        FROM cloud_warehouse_stock
        WHERE barcode IN
        <foreach collection="barcodes" item="barcode" open="(" separator="," close=")">#{barcode}</foreach>
        GROUP BY barcode
        </script>
        """
    )
    fun selectCloudStockByBarcodes(@Param("barcodes") barcodes: List<String>): List<BarcodeStockRow>
}

/** 箱库存按仓位拆分：主仓 / 进货仓 / 天猫仓 */
data class BarcodeBoxStockRow(
    var barcode: String = "",
    var mainStock: Int = 0,
    var purchaseStock: Int = 0,
    var tmallStock: Int = 0
)
