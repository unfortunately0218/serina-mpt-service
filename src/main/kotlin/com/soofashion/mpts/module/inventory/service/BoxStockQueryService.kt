package com.soofashion.mpts.module.inventory.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.inventory.dao.WarehouseBoxStockMapper
import com.soofashion.mpts.module.inventory.entity.WarehouseBoxStockEntity
import org.springframework.stereotype.Service

/**
 * 箱及仓位库存 分页查询
 *
 * 过滤：关键字（商品编码/国标码/款式编码/名称/系统箱号/箱号模糊）、库存类型、仓位、所在仓库。
 * 排序：warehouse_name, location, product_code。
 */
@Service
class BoxStockQueryService(
    private val boxStockMapper: WarehouseBoxStockMapper
) {

    fun page(
        pageNum: Long,
        pageSize: Long,
        keyword: String?,
        stockType: String?,
        location: String?,
        warehouseName: String?
    ): Page<WarehouseBoxStockEntity> {
        val wrapper = QueryWrapper<WarehouseBoxStockEntity>()
        if (!keyword.isNullOrBlank()) {
            val kw = keyword.trim()
            wrapper.and {
                it.like("product_code", kw)
                    .or().like("national_code", kw)
                    .or().like("style_code", kw)
                    .or().like("product_name", kw)
                    .or().like("system_box_no", kw)
                    .or().like("box_no", kw)
            }
        }
        wrapper.eq(!stockType.isNullOrBlank(), "stock_type", stockType?.trim())
            .like(!location.isNullOrBlank(), "location", location?.trim())
            .eq(!warehouseName.isNullOrBlank(), "warehouse_name", warehouseName?.trim())
            .orderByAsc("warehouse_name", "location", "product_code")
        return boxStockMapper.selectPage(Page(pageNum, pageSize), wrapper)
    }

    /** 仓库下拉选项 */
    fun warehouses(): List<String> = boxStockMapper.selectDistinctWarehouses()
}
