package com.soofashion.mpts.module.order.dto

/** 聚水潭订单分页查询 */
data class JstOrderQueryRequest(
    var page: Int = 1,
    var pageSize: Int = 20,
    var sortField: String? = null,
    var sortOrder: String? = null,
    var filters: List<JstOrderFilter> = emptyList()
)

/**
 * 通用筛选条件
 *
 * op：contains / eq / in / between / gte / lte
 * values：in、between 传多个值，其余传一个值。
 */
data class JstOrderFilter(
    var field: String = "",
    var op: String = "contains",
    var values: List<String> = emptyList()
)

data class JstOrderPageVO(
    val records: List<JstOrderRowVO> = emptyList(),
    val total: Long = 0,
    val page: Int = 1,
    val pageSize: Int = 20
)

data class JstOrderRowVO(
    val id: Long?,
    val internalOrderNo: String,
    val onlineOrderNo: String,
    val shopCode: String,
    val shopName: String,
    val shopShortName: String,
    val orderTime: String?,
    val buyerAccount: String,
    val status: String,
    val platformSite: String,
    val paymentTime: String?,
    val osn: String,
    val shipTime: String?,
    val productCode: String,
    val quantity: Int?,
    val unitPrice: String?,
    val storeName: String,
    val productAmount: String?,
    val payableAmount: String?,
    val paidAmount: String?,
    val deductionAmount: String?,
    val subOrderNo: String,
    val nationalCode: String,
    val onlineSubOrderNo: String,
    val supplier: String,
    val originalOnlineOrderNo: String,
    val brand: String,
    val productName: String,
    val colorSpec: String,
    val originalPrice: String?
)

data class JstOrderImportTaskVO(
    val id: Long,
    val status: String,
    val fileName: String,
    val resultJson: String?,
    val errorMessage: String?,
    val createTime: String?,
    val updateTime: String?
)

/** 聚水潭订单导入任务提交入参（兼容 JSON 请求体方式） */
data class JstOrderImportSubmitRequest(
    val key: String? = null,
    val fileName: String? = null
)
