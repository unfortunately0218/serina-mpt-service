package com.soofashion.mpts.module.inventory.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.inventory.dao.CloudWarehouseStockMapper
import com.soofashion.mpts.module.inventory.entity.CloudWarehouseStockEntity
import org.springframework.stereotype.Service

/**
 * 云仓库存 分页查询
 *
 * 过滤：关键字（条码/商品名称/品牌模糊）、品牌、分仓/门店、是否有库存。
 * 排序：available_stock desc, barcode asc（有货优先）。
 */
@Service
class CloudStockQueryService(
    private val stockMapper: CloudWarehouseStockMapper
) {

    fun page(
        pageNum: Long,
        pageSize: Long,
        keyword: String?,
        brandName: String?,
        branchName: String?,
        onlyInStock: Boolean?
    ): Page<CloudWarehouseStockEntity> {
        val wrapper = QueryWrapper<CloudWarehouseStockEntity>()
        if (!keyword.isNullOrBlank()) {
            val kw = keyword.trim()
            wrapper.and {
                it.like("barcode", kw)
                    .or().like("product_name", kw)
                    .or().like("brand_name", kw)
            }
        }
        wrapper.like(!brandName.isNullOrBlank(), "brand_name", brandName?.trim())
            .like(!branchName.isNullOrBlank(), "branch_name", branchName?.trim())
            .gt(onlyInStock == true, "available_stock", 0)
            .orderByDesc("available_stock")
            .orderByAsc("barcode")
        return stockMapper.selectPage(Page(pageNum, pageSize), wrapper)
    }
}
