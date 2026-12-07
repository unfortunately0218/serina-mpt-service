package com.soofashion.mpts.module.product.dto

import java.time.LocalDateTime

/**
 * 导出维度（前端渲染勾选面板）
 *
 * @param key 维度标识，导出时回传
 * @param title 表头文案
 * @param group 分组：basic/platform/price/stock/sales
 */
data class OfferingFieldDTO(
    val key: String,
    val title: String,
    val group: String
)

/**
 * 导出方案（服务器保存的维度组合）
 */
data class ProductExportSchemeDTO(
    val id: Long,
    val name: String,
    val exportType: String,
    val fields: List<String>,
    val isDefault: Boolean,
    val createTime: LocalDateTime?,
    val updateTime: LocalDateTime?
)

/**
 * 导出方案保存请求：新建时 id 为空，更新时走路径参数
 */
data class ProductExportSchemeSaveDTO(
    val name: String? = null,
    val exportType: String? = null,
    val fields: List<String>? = null,
    val isDefault: Boolean? = null
)
