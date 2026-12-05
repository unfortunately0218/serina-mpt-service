package com.soofashion.mpts.module.product.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.product.entity.ProductEntity
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Select

@Mapper
interface ProductMapper : BaseMapper<ProductEntity> {

    @Select("SELECT DISTINCT category FROM product WHERE category IS NOT NULL AND category <> '' ORDER BY category")
    fun selectDistinctCategories(): List<String>

    /** 存量标签原始值（JSON 数组字符串），由服务层汇总去重 */
    @Select("SELECT DISTINCT tags FROM product WHERE tags IS NOT NULL AND tags <> '' AND tags <> '[]'")
    fun selectDistinctTags(): List<String>

    /** 供应商与供应商编码组合，由服务层按供应商聚合 */
    @Select(
        "SELECT DISTINCT supplier, supplier_code AS supplierCode FROM product " +
            "WHERE supplier IS NOT NULL AND supplier <> '' ORDER BY supplier, supplier_code"
    )
    fun selectSupplierPairs(): List<ProductSupplierRow>
}

/** product 表供应商筛选原始行 */
data class ProductSupplierRow(
    val supplier: String = "",
    val supplierCode: String? = null
)
