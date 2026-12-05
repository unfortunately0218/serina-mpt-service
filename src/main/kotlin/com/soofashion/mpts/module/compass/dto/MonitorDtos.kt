package com.soofashion.mpts.module.compass.dto

import com.soofashion.mpts.module.compass.entity.CompassMonitorBatchEntity
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 监控批次创建/修改入参。阈值默认值与产品定义一致。
 * 监控从 startDate 起持续进行，直到手动停止；osns 为选中的款式。
 */
data class MonitorBatchPayload(
    var name: String = "",
    var startDate: String = "",
    var osns: List<String> = emptyList(),
    var highExposureRatio: BigDecimal = BigDecimal("2"),
    var lowExposureRatio: BigDecimal = BigDecimal("0.5"),
    var lowExposureActual: Int = 100,
    var highExposureActual: Int = 1000,
    var highClickRate: BigDecimal = BigDecimal("7"),
    var lowClickRate: BigDecimal = BigDecimal("3.5"),
    var highFavCartRatio: BigDecimal = BigDecimal("2.5"),
    var lowFavCartRatio: BigDecimal = BigDecimal("0.5"),
    var lowFavCartActual: Int = 2,
    var highFavCartActual: Int = 10,
    var hotDailySales: BigDecimal = BigDecimal("10"),
    var warmDailySales: BigDecimal = BigDecimal("3"),
    var slowDailySales: BigDecimal = BigDecimal("0.1")
)

/** 款式聚合查询结果（compass_sku_sales 按款号汇总） */
data class MonitorStyleAggregateRow(
    var osn: String = "",
    var styleName: String = "",
    var imageUrl: String? = null,
    var categoryId: String? = null,
    var categoryName: String = "",
    var msnCount: Int = 0,
    var activeDays: Int = 0,
    var exposureUv: Long = 0,
    var detailUv: Long = 0,
    var favoriteCount: Long = 0,
    var cartUv: Long = 0,
    var salesQty: Int = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO
)

/** 货号聚合查询结果（compass_sku_sales 按货号汇总） */
data class MonitorMsnAggregateRow(
    var msn: String = "",
    var osn: String = "",
    var styleName: String = "",
    var imageUrl: String? = null,
    var categoryId: String? = null,
    var categoryName: String = "",
    var activeDays: Int = 0,
    var exposureUv: Long = 0,
    var detailUv: Long = 0,
    var favoriteCount: Long = 0,
    var cartUv: Long = 0,
    var salesQty: Int = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO
)

/** 编码（货号/款号）在罗盘数据中的最早统计日期 */
data class CodeFirstDateRow(
    var code: String = "",
    var firstDate: LocalDate? = null
)

/** 批次快照汇总 */
data class MonitorStyleSummaryView(
    var styleCount: Long = 0,
    /** 快照内有效货号数 */
    var msnCount: Long = 0,
    var exposureUv: Long = 0,
    var detailUv: Long = 0,
    var favCartCount: Long = 0,
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO
) : Serializable

/** 批次详情：批次本身 + 汇总 + 筛选项 */
data class MonitorBatchDetailView(
    val batch: CompassMonitorBatchEntity,
    val summary: MonitorStyleSummaryView,
    val categories: List<String>,
    val manualTags: List<String>,
    val selectedCount: Int,
    /** 已选款式在罗盘数据中对应的货号数 */
    val selectedMsnCount: Int = 0
) : Serializable

/** 款式候选（选款弹窗） */
data class MonitorStyleOptionView(
    var osn: String = "",
    var msn: String = "",
    var styleName: String = "",
    var imageUrl: String? = null,
    var categoryId: String? = null,
    var categoryName: String = "",
    var msnCount: Int = 0,
    var lastStatDate: String? = null
) : Serializable

/** 选款候选聚合行（无搜索条件时先按覆盖索引聚合分页，再补充商品信息） */
data class MonitorStyleOptionAggregate(
    var osn: String = "",
    var msn: String = "",
    var msnCount: Int = 0,
    var lastDate: LocalDate? = null
)

/** 批次选款数量统计 */
data class BatchStyleCountRow(
    var batchId: Long = 0,
    var cnt: Int = 0
)

/** 批量添加款式入参（支持款号或货号，按空白/逗号/分号分隔） */
data class MonitorStyleCodePayload(
    var codes: String = ""
)

/** 批量添加时每个输入编码命中的款号（code 与 osn 不同说明输入的是货号） */
data class MonitorStyleResolvedCode(
    var code: String = "",
    var osn: String = ""
)

/** 批量添加款式结果 */
data class MonitorStyleCodeResolveResult(
    var styles: List<MonitorStyleOptionView> = emptyList(),
    var resolvedCodes: List<MonitorStyleResolvedCode> = emptyList(),
    var unmatched: List<String> = emptyList()
) : Serializable

/** 批量添加时命中的 款号-货号 关系 */
data class MonitorStyleCodeMatch(
    var osn: String = "",
    var msn: String = ""
)

/** 款式快照列表行（自动标签 + 手动标签） */
data class MonitorStyleView(
    val id: Long?,
    val osn: String,
    val styleName: String,
    val imageUrl: String?,
    val categoryName: String,
    val msnCount: Int,
    val activeDays: Int,
    val exposureUv: Long,
    val detailUv: Long,
    val favoriteCount: Long,
    val cartUv: Long,
    val favCartCount: Long,
    val salesQty: Int,
    val salesAmount: BigDecimal,
    val clickRate: BigDecimal,
    val dailySales: BigDecimal,
    val exposureRatio: BigDecimal,
    val favCartRatio: BigDecimal,
    val autoTags: List<String>,
    val manualTags: List<String>,
    val boxStock: Int = 0,
    val cloudStock: Int = 0,
    val totalStock: Int = 0,
    val sellableDays: BigDecimal? = null,
    /** 商详转化率（销量 / 商详UV，百分比） */
    val conversionRate: BigDecimal = BigDecimal.ZERO,
    val stockStatus: String = "NO_STOCK",
    val suggestions: List<String> = emptyList(),
    /** 首次上架时间（罗盘导出字段，缺失时回退最早统计日期） */
    val firstListedDate: LocalDate? = null,
    /** 重点关注标签：长期滞销 / 新品启动快 */
    val focusTags: List<String> = emptyList()
) : Serializable

/** 货号粒度监控列表行（货号列表模式） */
data class MonitorMsnView(
    val msn: String,
    val osn: String,
    val styleName: String,
    val imageUrl: String?,
    val categoryName: String,
    val activeDays: Int,
    val exposureUv: Long,
    val detailUv: Long,
    val favoriteCount: Long,
    val cartUv: Long,
    val favCartCount: Long,
    val salesQty: Int,
    val salesAmount: BigDecimal,
    val clickRate: BigDecimal,
    val dailySales: BigDecimal,
    val boxStock: Int = 0,
    val cloudStock: Int = 0,
    val totalStock: Int = 0,
    val sellableDays: BigDecimal? = null,
    val conversionRate: BigDecimal = BigDecimal.ZERO,
    val stockStatus: String = "NO_STOCK",
    val suggestions: List<String> = emptyList(),
    val firstListedDate: LocalDate? = null,
    val focusTags: List<String> = emptyList()
) : Serializable

/** 手动标签保存入参 */
data class MonitorTagPayload(
    var osn: String = "",
    var tags: List<String> = emptyList()
)

/** 监控数据导出文件（单个 sheet：销售/库存/优化建议汇总 + 款式明细） */
data class MonitorExportFile(
    val fileName: String,
    val content: ByteArray
)
