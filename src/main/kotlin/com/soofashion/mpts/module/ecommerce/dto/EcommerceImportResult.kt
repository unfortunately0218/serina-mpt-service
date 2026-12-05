package com.soofashion.mpts.module.ecommerce.dto

/**
 * 日销数据导入结果（按唯一键 upsert）。
 */
data class EcommerceImportResult(
    val success: Boolean,
    val message: String,
    val totalRows: Int = 0,
    val inserted: Int = 0,
    val updated: Int = 0,
    val skipped: Int = 0,
    val errors: List<String> = emptyList()
) {
    companion object {
        fun failure(vararg errors: String): EcommerceImportResult =
            EcommerceImportResult(
                success = false,
                message = "导入失败",
                errors = errors.toList()
            )
    }
}
