package com.soofashion.mpts.module.inventory.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.inventory.entity.WarehouseBoxStockEntity
import org.apache.ibatis.annotations.Delete
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select

@Mapper
interface WarehouseBoxStockMapper : BaseMapper<WarehouseBoxStockEntity> {

    /** 导入前清空整表（与批量写入同一事务，失败时回滚保留旧快照） */
    @Delete("DELETE FROM warehouse_box_stock")
    fun clearAll(): Int

    /**
     * 批量插入（导入用，单批最多 500 行）。
     */
    @Insert(
        """
        <script>
        INSERT INTO warehouse_box_stock
          (stock_type, box_no, product_code, national_code, style_code,
           supplier_style_no, supplier_product_code, product_name, product_tag, color_spec,
           quantity, total_volume, reserved_qty, standard_box_qty, location,
           location_group, warehouse_name, source_created_at, source_creator, source_modified_at,
           bound_outbound_no, unit_price, amount, supplier_name, system_box_no,
           batch_no, imported_at, imported_by)
        VALUES
        <foreach collection="list" item="r" separator=",">
          (#{r.stockType},#{r.boxNo},#{r.productCode},#{r.nationalCode},#{r.styleCode},
           #{r.supplierStyleNo},#{r.supplierProductCode},#{r.productName},#{r.productTag},#{r.colorSpec},
           #{r.quantity},#{r.totalVolume},#{r.reservedQty},#{r.standardBoxQty},#{r.location},
           #{r.locationGroup},#{r.warehouseName},#{r.sourceCreatedAt},#{r.sourceCreator},#{r.sourceModifiedAt},
           #{r.boundOutboundNo},#{r.unitPrice},#{r.amount},#{r.supplierName},#{r.systemBoxNo},
           #{r.batchNo},#{r.importedAt},#{r.importedBy})
        </foreach>
        </script>
        """
    )
    fun batchInsert(@Param("list") list: List<WarehouseBoxStockEntity>): Int

    /**
     * 更新导入：按业务唯一键 (system_box_no, product_code) 覆盖写入，保留未出现在文件中的旧行。
     */
    @Insert(
        """
        <script>
        INSERT INTO warehouse_box_stock
          (stock_type, box_no, product_code, national_code, style_code,
           supplier_style_no, supplier_product_code, product_name, product_tag, color_spec,
           quantity, total_volume, reserved_qty, standard_box_qty, location,
           location_group, warehouse_name, source_created_at, source_creator, source_modified_at,
           bound_outbound_no, unit_price, amount, supplier_name, system_box_no,
           batch_no, imported_at, imported_by)
        VALUES
        <foreach collection="list" item="r" separator=",">
          (#{r.stockType},#{r.boxNo},#{r.productCode},#{r.nationalCode},#{r.styleCode},
           #{r.supplierStyleNo},#{r.supplierProductCode},#{r.productName},#{r.productTag},#{r.colorSpec},
           #{r.quantity},#{r.totalVolume},#{r.reservedQty},#{r.standardBoxQty},#{r.location},
           #{r.locationGroup},#{r.warehouseName},#{r.sourceCreatedAt},#{r.sourceCreator},#{r.sourceModifiedAt},
           #{r.boundOutboundNo},#{r.unitPrice},#{r.amount},#{r.supplierName},#{r.systemBoxNo},
           #{r.batchNo},#{r.importedAt},#{r.importedBy})
        </foreach>
        ON DUPLICATE KEY UPDATE
          stock_type = VALUES(stock_type), box_no = VALUES(box_no),
          national_code = VALUES(national_code), style_code = VALUES(style_code),
          supplier_style_no = VALUES(supplier_style_no), supplier_product_code = VALUES(supplier_product_code),
          product_name = VALUES(product_name), product_tag = VALUES(product_tag), color_spec = VALUES(color_spec),
          quantity = VALUES(quantity), total_volume = VALUES(total_volume), reserved_qty = VALUES(reserved_qty),
          standard_box_qty = VALUES(standard_box_qty), location = VALUES(location),
          location_group = VALUES(location_group), warehouse_name = VALUES(warehouse_name),
          source_created_at = VALUES(source_created_at), source_creator = VALUES(source_creator),
          source_modified_at = VALUES(source_modified_at), bound_outbound_no = VALUES(bound_outbound_no),
          unit_price = VALUES(unit_price), amount = VALUES(amount), supplier_name = VALUES(supplier_name),
          batch_no = VALUES(batch_no), imported_at = VALUES(imported_at), imported_by = VALUES(imported_by)
        </script>
        """
    )
    fun batchUpsert(@Param("list") list: List<WarehouseBoxStockEntity>): Int

    /** 仓库下拉选项：取当前库存表中实际存在的仓库名 */
    @Select(
        """
        SELECT DISTINCT warehouse_name
        FROM warehouse_box_stock
        WHERE warehouse_name IS NOT NULL AND warehouse_name <> ''
        ORDER BY warehouse_name
        """
    )
    fun selectDistinctWarehouses(): List<String>
}
