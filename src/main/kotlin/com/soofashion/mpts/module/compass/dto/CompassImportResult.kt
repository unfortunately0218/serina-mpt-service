package com.soofashion.mpts.module.compass.dto

import java.io.Serializable

/**
 * 罗盘货号粒度销售明细 导入结果
 *
 * @param success 是否校验通过并已写入
 * @param message 摘要
 * @param batchNo 本次导入批次号
 * @param totalRows 参与解析的数据行数（非空行）
 * @param inserted 新增行数（(stat_date,product_id) 此前不存在）
 * @param updated 更新行数（(stat_date,product_id) 已存在，走 ON DUPLICATE KEY UPDATE）
 * @param skipped 跳过的空行数
 * @param errors 行级错误明细（行号 + 原因）
 */
data class CompassImportResult(
    val success: Boolean = false,
    val message: String = "",
    val batchNo: String = "",
    val totalRows: Int = 0,
    val inserted: Int = 0,
    val updated: Int = 0,
    val skipped: Int = 0,
    val errors: List<String> = emptyList()
) : Serializable {

    companion object {
        fun failure(batchNo: String, errors: List<String>): CompassImportResult =
            CompassImportResult(
                success = false,
                batchNo = batchNo,
                message = "校验未通过，共 ${errors.size} 处错误，未写入",
                errors = errors
            )
    }
}
