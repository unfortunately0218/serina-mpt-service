package com.soofashion.mpts.module.product.dto

/**
 * 商品货号成本 / 底价导入结果
 */
data class ProductPriceImportResult(
    val success: Boolean = false,
    val message: String = "",
    /** 有效数据行数 */
    val totalRows: Int = 0,
    /** 新增货号数 */
    val inserted: Int = 0,
    /** 更新货号数 */
    val updated: Int = 0,
    /** 未填写任何价格而跳过的行数 */
    val skipped: Int = 0,
    /** 错误明细（最多 50 条） */
    val errors: List<String> = emptyList()
)

/**
 * 导入模板文件
 */
data class ProductPriceTemplateFile(
    val fileName: String,
    val content: ByteArray
)
