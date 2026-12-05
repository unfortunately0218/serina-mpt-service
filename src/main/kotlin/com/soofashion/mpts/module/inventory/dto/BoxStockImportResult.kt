package com.soofashion.mpts.module.inventory.dto

import java.io.Serializable

/**
 * 箱及仓位库存 导入结果
 *
 * @param success 是否校验通过并已写入
 * @param message 摘要
 * @param batchNo 本次导入批次号
 * @param totalRows 参与解析的数据行数（非空行）
 * @param imported 写入行数（整表覆盖后的总行数）
 * @param skipped 跳过的空行数
 * @param errors 行级错误明细（行号 + 原因）
 */
data class BoxStockImportResult(
    val success: Boolean = false,
    val message: String = "",
    val batchNo: String = "",
    val totalRows: Int = 0,
    val imported: Int = 0,
    val skipped: Int = 0,
    val errors: List<String> = emptyList()
) : Serializable {

    companion object {
        /** 最多保留 200 条错误明细，避免 result_json 超长 */
        fun failure(batchNo: String, errors: List<String>): BoxStockImportResult =
            BoxStockImportResult(
                success = false,
                batchNo = batchNo,
                message = "校验未通过，共 ${errors.size} 处错误，未写入",
                errors = errors.take(200)
            )
    }
}
