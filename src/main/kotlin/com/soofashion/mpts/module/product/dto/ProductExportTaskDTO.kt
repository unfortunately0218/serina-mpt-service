package com.soofashion.mpts.module.product.dto

/**
 * 商品导出任务参数
 *
 * ids 非空时按勾选商品导出，否则按筛选条件导出。
 */
data class ProductExportTaskDTO(
    val exportType: String? = null,
    val ids: List<Long>? = null,
    val name: String? = null,
    val osn: List<String>? = null,
    val msn: List<String>? = null,
    val category: List<String>? = null,
    val brandSn: List<String>? = null,
    val supplier: List<String>? = null,
    val supplierCode: List<String>? = null,
    val status: Int? = null
)
