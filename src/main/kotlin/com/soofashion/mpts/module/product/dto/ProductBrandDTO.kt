package com.soofashion.mpts.module.product.dto

/**
 * 新增品牌
 */
data class ProductBrandCreateDTO(
    var brandSn: String = "",
    var brandName: String = "",
    var remark: String = ""
)

/**
 * 更新品牌（品牌SN创建后不可修改）
 */
data class ProductBrandUpdateDTO(
    var brandName: String? = null,
    var remark: String? = null
)
