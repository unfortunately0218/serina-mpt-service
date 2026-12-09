package com.soofashion.mpts.module.wps.dto

import java.io.Serializable

/** 金山文档对接状态：前端据此决定是否展示补货在途相关功能 */
data class WpsStatus(
    /** AppID / AppSecret 均已配置 */
    val configured: Boolean = false,
    /** 已持有可用令牌（access/refresh） */
    val authorized: Boolean = false,
    val authorizedAt: String? = null,
    val appId: String = "",
    val docLink: String = "",
    val docToken: String = "",
    /** OAuth2 回调网关，可直接粘贴到 WPS 开放平台 */
    val callbackUrl: String = "",
    val lastImportAt: String? = null,
    val lastImportCount: Int = 0,
    /** 最近一次授权失败信息（仅用于排查，不含券值） */
    val authError: String? = null
) : Serializable

/** 云盘文档选择项 */
data class WpsDocItem(
    val name: String = "",
    val token: String = "",
    val modifiedAt: String? = null
) : Serializable

/** 保存文档链接 / 文档ID */
data class WpsDocRequest(
    val link: String? = null,
    val token: String? = null
)

/** 表格预览（按条码 + 回货时间聚合） */
data class WpsPreview(
    val docTitle: String = "",
    val sheetName: String = "",
    val rows: List<WpsPreviewRow> = emptyList(),
    val arrivals: List<WpsArrivalOption> = emptyList(),
    val totalRows: Int = 0,
    val invalidRows: Int = 0,
    val totalQty: Long = 0
) : Serializable

data class WpsPreviewRow(
    val barcode: String = "",
    val qty: Int = 0,
    /** yyyy-MM-dd；无法解析时为空 */
    val arrival: String? = null
) : Serializable

data class WpsArrivalOption(
    val date: String = "",
    val qty: Long = 0,
    val barcodeCount: Int = 0
) : Serializable

/** 导入补货在途：arrivals 为空表示导入表格全部行 */
data class WpsImportRequest(
    val arrivals: List<String>? = null
)

data class WpsImportResult(
    val barcodeCount: Int = 0,
    val totalQty: Long = 0,
    val arrivals: List<String> = emptyList(),
    val skippedRows: Int = 0,
    val message: String = ""
) : Serializable

/** 断货预估「回货时间」筛选项 */
data class InTransitArrivalOption(
    val date: String = "",
    val qty: Long = 0,
    val barcodeCount: Int = 0
) : Serializable
