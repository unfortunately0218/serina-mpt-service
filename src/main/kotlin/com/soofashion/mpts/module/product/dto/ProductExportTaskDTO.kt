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
    val status: Int? = null,
    /** 销售分层筛选（与列表一致） */
    val salesTier: List<String>? = null,
    /** 平台独占筛选（平台名或 NONE） */
    val exclusivePlatform: List<String>? = null,
    /** 平台保留筛选（平台名或 NONE） */
    val reservedPlatform: List<String>? = null,
    /** 季节筛选（如 2026冬，按款号推导） */
    val seasons: List<String>? = null,
    /** 是否线下款（按唯品会款号前缀分仓判定） */
    val offlineStyle: Boolean? = null,
    /** 货盘表导出维度 key（见 OfferingFields）；为空表示导出全部维度 */
    val fields: List<String>? = null
)
