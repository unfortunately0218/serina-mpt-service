package com.soofashion.mpts.module.inventory.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.inventory.entity.CloudWarehouseStockEntity
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param

@Mapper
interface CloudWarehouseStockMapper : BaseMapper<CloudWarehouseStockEntity> {

    /**
     * 批量插入（导入用，单批最多 500 行）。
     */
    @Insert(
        """
        <script>
        INSERT INTO cloud_warehouse_stock
          (barcode, product_name, brand_name, branch_name, available_stock,
           south_return_stock, east_return_stock, batch_no, imported_at, imported_by)
        VALUES
        <foreach collection="list" item="r" separator=",">
          (#{r.barcode},#{r.productName},#{r.brandName},#{r.branchName},#{r.availableStock},
           #{r.southReturnStock},#{r.eastReturnStock},#{r.batchNo},#{r.importedAt},#{r.importedBy})
        </foreach>
        </script>
        """
    )
    fun batchInsert(@Param("list") list: List<CloudWarehouseStockEntity>): Int

    /**
     * 更新导入：按业务唯一键 (barcode, branch_name) 覆盖写入，保留未出现在文件中的旧行。
     */
    @Insert(
        """
        <script>
        INSERT INTO cloud_warehouse_stock
          (barcode, product_name, brand_name, branch_name, available_stock,
           south_return_stock, east_return_stock, batch_no, imported_at, imported_by)
        VALUES
        <foreach collection="list" item="r" separator=",">
          (#{r.barcode},#{r.productName},#{r.brandName},#{r.branchName},#{r.availableStock},
           #{r.southReturnStock},#{r.eastReturnStock},#{r.batchNo},#{r.importedAt},#{r.importedBy})
        </foreach>
        ON DUPLICATE KEY UPDATE
          product_name = VALUES(product_name), brand_name = VALUES(brand_name),
          available_stock = VALUES(available_stock), south_return_stock = VALUES(south_return_stock),
          east_return_stock = VALUES(east_return_stock),
          batch_no = VALUES(batch_no), imported_at = VALUES(imported_at), imported_by = VALUES(imported_by)
        </script>
        """
    )
    fun batchUpsert(@Param("list") list: List<CloudWarehouseStockEntity>): Int
}
