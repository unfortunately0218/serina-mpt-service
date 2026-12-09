package com.soofashion.mpts.module.compass.dto

import java.math.BigDecimal
import java.time.LocalDate

/** 区间核心指标（销售额/销量/流量/转化） */
data class CompassAnalysisMetrics(
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    /** 件单价 = 销售额 / 销量 */
    val avgPrice: BigDecimal = BigDecimal.ZERO,
    val exposureUv: Long = 0,
    val detailUv: Long = 0,
    val favoriteCount: Long = 0,
    val cartUv: Long = 0,
    val customerCount: Long = 0,
    val brandNewCustomerCount: Long = 0,
    val activeStyles: Int = 0,
    val activeMsns: Int = 0,
    /** 区间内在架（上架状态快照）过的货号去重数 */
    val onlineMsns: Int = 0,
    /** 动销率 = 动销货号 / 在线货号，百分比 */
    val sellThroughRate: BigDecimal = BigDecimal.ZERO,
    /** 点击率 = 商详UV / 曝光UV，百分比 */
    val clickRate: BigDecimal = BigDecimal.ZERO,
    /** 成交转化 = 销量 / 商详UV，百分比 */
    val conversionRate: BigDecimal = BigDecimal.ZERO,
    /** 曝光UV价值 = 销售额 / 曝光UV */
    val uvValue: BigDecimal = BigDecimal.ZERO,
    /** 客单价 = 销售额 / 客户数 */
    val customerPrice: BigDecimal = BigDecimal.ZERO
)

/** 指标环比（百分比；上期为 0 时返回 null） */
data class CompassAnalysisChanges(
    val salesQty: BigDecimal? = null,
    val salesAmount: BigDecimal? = null,
    val avgPrice: BigDecimal? = null,
    val exposureUv: BigDecimal? = null,
    val detailUv: BigDecimal? = null,
    val customerCount: BigDecimal? = null,
    val activeMsns: BigDecimal? = null,
    val clickRate: BigDecimal? = null,
    val conversionRate: BigDecimal? = null
)

/** 日趋势点 */
data class CompassAnalysisTrendPoint(
    val statDate: LocalDate,
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val exposureUv: Long = 0,
    val detailUv: Long = 0,
    val customerCount: Long = 0,
    val clickRate: BigDecimal = BigDecimal.ZERO
)

/** 原始聚合行：区间汇总 */
data class CompassAnalysisTotalsRow(
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var exposureUv: Long = 0,
    var detailUv: Long = 0,
    var favoriteCount: Long = 0,
    var cartUv: Long = 0,
    var customerCount: Long = 0,
    var brandNewCustomerCount: Long = 0,
    var activeStyles: Int = 0,
    var activeMsns: Int = 0
)

/** 原始聚合行：按日汇总 */
data class CompassAnalysisDailyRow(
    var statDate: LocalDate? = null,
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var exposureUv: Long = 0,
    var detailUv: Long = 0,
    var customerCount: Long = 0
)

/** 原始聚合行：按三级分类汇总（最后一行 totalRow=1 为 WITH ROLLUP 的合计行） */
data class CompassAnalysisCategoryRow(
    var name: String = "",
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var exposureUv: Long = 0,
    var detailUv: Long = 0,
    var favoriteCount: Long = 0,
    var cartUv: Long = 0,
    var customerCount: Long = 0,
    var activeStyles: Int = 0,
    var activeMsns: Int = 0,
    var onlineMsns: Int = 0,
    var totalRow: Int = 0
)

/** 原始聚合行：按三级分类统计在架货号去重数（totalRow=1 为 WITH ROLLUP 的合计行） */
data class CompassAnalysisCategoryOnlineRow(
    var name: String = "",
    var onlineMsns: Int = 0,
    var totalRow: Int = 0
)

/** 原始聚合行：按件单价价格段汇总 */
data class CompassAnalysisPriceBandRow(
    var name: String = "",
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO
)

/** 分类分析项：指标 + 占比 + 环比 */
data class CompassCategoryAnalysisItem(
    val name: String = "",
    val metrics: CompassAnalysisMetrics = CompassAnalysisMetrics(),
    /** 销量占比，百分比 */
    val salesQtyShare: BigDecimal = BigDecimal.ZERO,
    /** 销售额占比，百分比 */
    val salesAmountShare: BigDecimal = BigDecimal.ZERO,
    val changes: CompassAnalysisChanges = CompassAnalysisChanges()
)

/** 价格段分析项 */
data class CompassPriceBandAnalysisItem(
    val name: String = "",
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val avgPrice: BigDecimal = BigDecimal.ZERO,
    val salesQtyShare: BigDecimal = BigDecimal.ZERO,
    val salesAmountShare: BigDecimal = BigDecimal.ZERO
)

/** 销售数据总览 */
data class CompassSalesOverviewResponse(
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val prevStartDate: LocalDate? = null,
    val prevEndDate: LocalDate? = null,
    /** 对比周期：prev / lastMonth / lastYear / none */
    val compareMode: String = "prev",
    val days: Int = 14,
    val current: CompassAnalysisMetrics = CompassAnalysisMetrics(),
    val changes: CompassAnalysisChanges = CompassAnalysisChanges(),
    /** 趋势粒度：day=按日，month=按月（区间为整月且超过 3 个月） */
    val trendGranularity: String = "day",
    val trend: List<CompassAnalysisTrendPoint> = emptyList(),
    /** 销售额 Top 10 三级分类 */
    val topCategories: List<CompassCategoryAnalysisItem> = emptyList(),
    val priceBands: List<CompassPriceBandAnalysisItem> = emptyList()
)

/** 销售三级品类分析 */
data class CompassCategoryAnalysisResponse(
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val prevStartDate: LocalDate? = null,
    val prevEndDate: LocalDate? = null,
    /** 对比周期：prev / lastMonth / lastYear / none */
    val compareMode: String = "prev",
    val days: Int = 14,
    val total: CompassAnalysisMetrics = CompassAnalysisMetrics(),
    val changes: CompassAnalysisChanges = CompassAnalysisChanges(),
    val categories: List<CompassCategoryAnalysisItem> = emptyList()
)

/** 供应商销售分析 */
data class CompassSupplierAnalysisResponse(
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val prevStartDate: LocalDate? = null,
    val prevEndDate: LocalDate? = null,
    /** 对比周期：prev / lastMonth / lastYear / none */
    val compareMode: String = "prev",
    val days: Int = 14,
    val total: CompassAnalysisMetrics = CompassAnalysisMetrics(),
    val changes: CompassAnalysisChanges = CompassAnalysisChanges(),
    val suppliers: List<CompassCategoryAnalysisItem> = emptyList()
)

/** 未设置供应商的货号明细 */
data class CompassSupplierUnsetMsnRow(
    val msn: String = "",
    val osn: String = "",
    val productName: String = "",
    val categoryName: String = "",
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    /** 件单价 = 销售额 / 销量 */
    val avgPrice: BigDecimal = BigDecimal.ZERO,
    val exposureUv: Long = 0,
    val detailUv: Long = 0,
    val customerCount: Long = 0
)

/** 单个三级分类的按日原始趋势行 */
data class CompassCategoryTrendRow(
    val statDate: LocalDate,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val salesQty: Long = 0
)

/** 三级分类按日趋势点 */
data class CompassCategoryTrendPoint(
    val statDate: LocalDate,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val salesQty: Long = 0,
    /** 占当日全部三级分类销售额的比例，百分比 */
    val salesAmountShare: BigDecimal = BigDecimal.ZERO,
    /** 占当日全部三级分类销量的比例，百分比 */
    val salesQtyShare: BigDecimal = BigDecimal.ZERO
)

/** 全部三级分类的按日合计（用于占比分母） */
data class CompassCategoryDailyTotal(
    val statDate: LocalDate,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val salesQty: Long = 0
)

/** 单个三级分类到日销售趋势 */
data class CompassCategoryTrendResponse(
    val categoryName: String = "",
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val totalAmount: BigDecimal = BigDecimal.ZERO,
    val totalQty: Long = 0,
    val points: List<CompassCategoryTrendPoint> = emptyList()
)

/** 原始行：单个新品货号在区间内的汇总 */
data class CompassNewProductRow(
    var msn: String = "",
    var firstDate: LocalDate? = null,
    var osn: String? = null,
    var productName: String? = null,
    var imageUrl: String? = null,
    var categoryName: String? = null,
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var exposureUv: Long = 0,
    var detailUv: Long = 0,
    var customerCount: Long = 0
)

/** 新品动销汇总 */
data class CompassNewProductSummary(
    val newMsns: Int = 0,
    val activeMsns: Int = 0,
    /** 新品货号动销率，百分比 */
    val msnActiveRate: BigDecimal = BigDecimal.ZERO,
    val newStyles: Int = 0,
    val activeStyles: Int = 0,
    /** 新品款号动销率，百分比 */
    val styleActiveRate: BigDecimal = BigDecimal.ZERO,
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val avgPrice: BigDecimal = BigDecimal.ZERO,
    val exposureUv: Long = 0,
    val detailUv: Long = 0,
    val clickRate: BigDecimal = BigDecimal.ZERO,
    val conversionRate: BigDecimal = BigDecimal.ZERO,
    /** 同区间全量销售额，用于计算新品销售占比 */
    val totalSalesAmount: BigDecimal = BigDecimal.ZERO,
    val salesAmountShare: BigDecimal = BigDecimal.ZERO
)

/** 新品按首次上架日期拆解 */
data class CompassNewProductTrendPoint(
    val statDate: LocalDate,
    val newMsns: Int = 0,
    val activeMsns: Int = 0,
    val activeRate: BigDecimal = BigDecimal.ZERO,
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO
)

/** 新品按三级分类拆解 */
data class CompassNewProductCategoryItem(
    val name: String = "",
    val newMsns: Int = 0,
    val activeMsns: Int = 0,
    val activeRate: BigDecimal = BigDecimal.ZERO,
    val newStyles: Int = 0,
    val activeStyles: Int = 0,
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val avgPrice: BigDecimal = BigDecimal.ZERO,
    val salesAmountShare: BigDecimal = BigDecimal.ZERO
)

/** 新品明细项 */
data class CompassNewProductItem(
    val msn: String = "",
    val osn: String? = null,
    val productName: String? = null,
    val imageUrl: String? = null,
    val categoryName: String? = null,
    val firstDate: LocalDate? = null,
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val exposureUv: Long = 0,
    val detailUv: Long = 0,
    val clickRate: BigDecimal = BigDecimal.ZERO,
    val active: Boolean = false
)

/** 新品动销汇总对比（百分比；上期为 0 或未开启对比时为 null） */
data class CompassNewProductChanges(
    val newMsns: BigDecimal? = null,
    val activeMsns: BigDecimal? = null,
    val msnActiveRate: BigDecimal? = null,
    val newStyles: BigDecimal? = null,
    val activeStyles: BigDecimal? = null,
    val styleActiveRate: BigDecimal? = null,
    val salesQty: BigDecimal? = null,
    val salesAmount: BigDecimal? = null,
    val avgPrice: BigDecimal? = null,
    val salesAmountShare: BigDecimal? = null,
    val clickRate: BigDecimal? = null,
    val conversionRate: BigDecimal? = null
)

/** 各仓在线货号：单仓汇总（货号维度） */
data class CompassWarehouseOnlineItem(
    val warehouse: String = "",
    /** 在线货号数（货号维度） */
    val onlineMsns: Int = 0,
    /** 涉及款号数（按款号去重） */
    val styleCount: Int = 0,
    /** 货号数占全部在线货号，百分比 */
    val msnShare: BigDecimal = BigDecimal.ZERO,
    /** 动销货号数：所选单日该货号销量 > 0 */
    val activeMsns: Int = 0,
    /** 动销货号占该仓在线货号，百分比 */
    val activeRate: BigDecimal = BigDecimal.ZERO,
    /** 当月新品货号数：当天上架且首次出现在所选日期所在月份 */
    val monthNewMsns: Int = 0,
    /** 当月新品占该仓在线货号，百分比 */
    val monthNewShare: BigDecimal = BigDecimal.ZERO
)

/** 各仓在线货号：品类/价格段明细（货号维度） */
data class CompassWarehouseOnlineDimensionItem(
    val warehouse: String = "",
    val name: String = "",
    /** 货号数 */
    val onlineMsns: Int = 0,
    /** 占该仓在线货号，百分比 */
    val msnShare: BigDecimal = BigDecimal.ZERO
)

/** 各仓在线货号：货号明细 */
data class CompassWarehouseOnlineMsnItem(
    val warehouse: String = "",
    /** 货号 MSN */
    val msn: String = "",
    /** 款号 OSN */
    val osn: String = "",
    val categoryName: String = "",
    /** 价格段（按货号最近成交价） */
    val priceBand: String = "",
    /** 所选单日该货号销量是否大于 0 */
    val isActive: Boolean = false,
    /** 所选单日该货号销量合计 */
    val salesQty: BigDecimal = BigDecimal.ZERO
)

/** 各仓在线货号分析（单日快照） */
data class CompassWarehouseOnlineResponse(
    /** 在线快照日期（单日） */
    val statDate: LocalDate? = null,
    /** 结果中出现的仓库（按主仓、线下款、其他排序） */
    val warehouses: List<String> = emptyList(),
    val summary: CompassWarehouseOnlineItem = CompassWarehouseOnlineItem(warehouse = "合计"),
    val byWarehouse: List<CompassWarehouseOnlineItem> = emptyList(),
    val byCategory: List<CompassWarehouseOnlineDimensionItem> = emptyList(),
    val byPriceBand: List<CompassWarehouseOnlineDimensionItem> = emptyList(),
    val byMsn: List<CompassWarehouseOnlineMsnItem> = emptyList()
)

/** 原始行：在线货号快照 */
data class CompassOnlineMsnRow(
    var warehouseName: String = "",
    var msn: String = "",
    var osn: String = "",
    var categoryName: String? = null,
    /** 该货号在所选单日的销量合计 */
    var salesQty: BigDecimal? = null
)

/** 原始行：货号最近成交价 */
data class CompassStylePriceRow(
    var msn: String = "",
    var price: BigDecimal? = null
)

/** 汇总表：区间动销去重计数 */
data class CompassActiveCountRow(
    var activeMsns: Int = 0,
    var activeStyles: Int = 0
)

/** 汇总表：三级分类动销去重计数 */
data class CompassActiveCategoryRow(
    var name: String = "",
    var activeMsns: Int = 0,
    var activeStyles: Int = 0
)

/** 新品动销率分析 */
data class CompassNewProductAnalysisResponse(
    /** range=区间动销；launch=上新当月；next=上新次月 */
    val mode: String = "range",
    /** 上新月份 yyyy-MM，仅 launch/next 模式有值 */
    val launchMonth: String? = null,
    /** 动销统计区间 */
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    /** 上新批次区间（首次上架落在该区间） */
    val cohortStartDate: LocalDate? = null,
    val cohortEndDate: LocalDate? = null,
    /** 对比动销统计区间 */
    val prevStartDate: LocalDate? = null,
    val prevEndDate: LocalDate? = null,
    val compareMode: String = "prev",
    val days: Int = 14,
    val summary: CompassNewProductSummary = CompassNewProductSummary(),
    val changes: CompassNewProductChanges = CompassNewProductChanges(),
    val trend: List<CompassNewProductTrendPoint> = emptyList(),
    val categories: List<CompassNewProductCategoryItem> = emptyList(),
    /** 按销售额降序的新品明细（最多 100 条） */
    val products: List<CompassNewProductItem> = emptyList()
)

/** 单品分析（分页）：区间内按货号或款号聚合 */
data class CompassProductAnalysisPage(
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    /** 聚合粒度：msn（货号）/ osn（款号） */
    val granularity: String = "msn",
    val pageNum: Long = 1,
    val pageSize: Long = 20,
    val total: Long = 0,
    val rows: List<CompassProductAnalysisItem> = emptyList()
)

/** 单品分析项：货号/款号维度区间汇总（款号粒度时 msn 取代表货号） */
data class CompassProductAnalysisItem(
    val msn: String = "",
    val osn: String? = null,
    val productName: String? = null,
    val imageUrl: String? = null,
    /** 唯品会商品链接 */
    val productUrl: String? = null,
    val categoryName: String = "",
    /** 仓库（按款号前缀规则匹配） */
    val warehouse: String = "",
    /** 该款号包含的货号数（货号粒度固定为 1） */
    val msnCount: Int = 1,
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    /** 件单价 = 销售额 / 销量 */
    val avgPrice: BigDecimal = BigDecimal.ZERO,
    val exposureUv: Long = 0,
    val detailUv: Long = 0,
    val favoriteCount: Long = 0,
    val cartUv: Long = 0,
    /** 点击率 = 商详UV / 曝光UV，百分比 */
    val clickRate: BigDecimal = BigDecimal.ZERO,
    /** 成交转化 = 销量 / 商详UV，百分比 */
    val conversionRate: BigDecimal = BigDecimal.ZERO,
    /** 加购率 = 加购数 / 商详UV，百分比 */
    val cartRate: BigDecimal = BigDecimal.ZERO,
    /** 曝光UV价值 = 销售额 / 曝光UV */
    val exposureUvValue: BigDecimal = BigDecimal.ZERO,
    /** 商详UV价值 = 销售额 / 商详UV */
    val detailUvValue: BigDecimal = BigDecimal.ZERO,
    val customerCount: Long = 0,
    /** 客单价 = 销售额 / 客户数 */
    val customerPrice: BigDecimal = BigDecimal.ZERO,
    /** 区间内有销量的天数 */
    val activeDays: Int = 0
)

/** 原始行：单品区间聚合 */
data class CompassProductAnalysisRow(
    var msn: String = "",
    var osn: String? = null,
    var productName: String? = null,
    var imageUrl: String? = null,
    var productUrl: String? = null,
    var categoryName: String = "",
    var warehouse: String = "",
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var exposureUv: Long = 0,
    var detailUv: Long = 0,
    var favoriteCount: Long = 0,
    var cartUv: Long = 0,
    var customerCount: Long = 0,
    var activeDays: Int = 0
)

/** 原始行：单品轻量聚合（走覆盖索引，商品信息单独查询） */
data class CompassProductAggRow(
    var msn: String = "",
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var exposureUv: Long = 0,
    var detailUv: Long = 0,
    var favoriteCount: Long = 0,
    var cartUv: Long = 0,
    var customerCount: Long = 0,
    var activeDays: Int = 0
)

/** 原始行：货号商品信息（款号/名称/图片/链接/分类） */
data class CompassProductMetaRow(
    var msn: String = "",
    var osn: String? = null,
    var productName: String? = null,
    var imageUrl: String? = null,
    var productUrl: String? = null,
    var categoryName: String? = null
)

/** 款号粒度的来源行：货号区间聚合 + 商品基础信息 */
data class CompassProductOsnSourceRow(
    var msn: String = "",
    var osn: String? = null,
    var productName: String? = null,
    var imageUrl: String? = null,
    var productUrl: String? = null,
    var categoryName: String? = null,
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var exposureUv: Long = 0,
    var detailUv: Long = 0,
    var favoriteCount: Long = 0,
    var cartUv: Long = 0,
    var customerCount: Long = 0
)

/** 款号粒度动销天数：区间内有销量的自然日数 */
data class CompassProductActiveDaysRow(
    var grp: String = "",
    var activeDays: Int = 0
)

/** 原始行：分仓按日销售与流量 */
data class CompassWarehouseDailyRow(
    var statDate: LocalDate? = null,
    var warehouse: String = "",
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var exposureUv: Long = 0,
    var detailUv: Long = 0,
    var cartUv: Long = 0,
    var customerCount: Long = 0
)

/** 原始行：分仓按日拒退数量 */
data class CompassWarehouseRejectDailyRow(
    var statDate: LocalDate? = null,
    var warehouse: String = "",
    var rejectQty: Long = 0
)

/** 原始行：分仓按日在线货号/款号快照 */
data class CompassWarehouseOnlineDailyRow(
    var statDate: LocalDate? = null,
    var warehouse: String = "",
    var onlineMsns: Int = 0,
    var onlineStyles: Int = 0
)

/** 各仓销售时间轴：单日单仓指标 */
data class CompassWarehouseTimelinePoint(
    val statDate: LocalDate,
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    /** 在线货号数（当日「上架」快照去重） */
    val onlineMsns: Int = 0,
    /** 在线款号数（当日「上架」快照去重） */
    val onlineStyles: Int = 0,
    val exposureUv: Long = 0,
    val detailUv: Long = 0,
    val cartUv: Long = 0,
    val customerCount: Long = 0,
    val rejectQty: Long = 0,
    /** 点击率 = 商详UV / 曝光UV，百分比 */
    val clickRate: BigDecimal = BigDecimal.ZERO,
    /** 加购率 = 加购UV / 商详UV，百分比 */
    val cartRate: BigDecimal = BigDecimal.ZERO,
    /** 转化率 = 客户数 / 商详UV，百分比 */
    val conversionRate: BigDecimal = BigDecimal.ZERO,
    /** 曝光UV价值 = 销售额 / 曝光UV，保留 2 位小数 */
    val exposureValue: BigDecimal = BigDecimal.ZERO,
    /** 商详UV价值 = 销售额 / 商详UV，保留 2 位小数 */
    val detailValue: BigDecimal = BigDecimal.ZERO,
    /** 拒退率 = 拒退数量 / 销售量，百分比 */
    val rejectRate: BigDecimal = BigDecimal.ZERO
)

/** 各仓销售时间轴：区间汇总（在线货号/款号为日均） */
data class CompassWarehouseTimelineSummary(
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val onlineMsns: Int = 0,
    val onlineStyles: Int = 0,
    val exposureUv: Long = 0,
    val detailUv: Long = 0,
    val cartUv: Long = 0,
    val customerCount: Long = 0,
    val rejectQty: Long = 0,
    val clickRate: BigDecimal = BigDecimal.ZERO,
    val cartRate: BigDecimal = BigDecimal.ZERO,
    val conversionRate: BigDecimal = BigDecimal.ZERO,
    val exposureValue: BigDecimal = BigDecimal.ZERO,
    val detailValue: BigDecimal = BigDecimal.ZERO,
    val rejectRate: BigDecimal = BigDecimal.ZERO
)

/** 各仓销售时间轴：同比变化（百分比；去年同期为 0 时返回 null） */
data class CompassWarehouseTimelineChanges(
    val salesQty: BigDecimal? = null,
    val salesAmount: BigDecimal? = null,
    val onlineMsns: BigDecimal? = null,
    val onlineStyles: BigDecimal? = null,
    val clickRate: BigDecimal? = null,
    val cartRate: BigDecimal? = null,
    val conversionRate: BigDecimal? = null,
    val exposureValue: BigDecimal? = null,
    val detailValue: BigDecimal? = null,
    val rejectRate: BigDecimal? = null
)

/** 各仓销售时间轴：单仓序列（去年同期按本期日期逐日对齐） */
data class CompassWarehouseTimelineSeries(
    val warehouse: String = "",
    val current: List<CompassWarehouseTimelinePoint> = emptyList(),
    val lastYear: List<CompassWarehouseTimelinePoint> = emptyList(),
    val currentSummary: CompassWarehouseTimelineSummary = CompassWarehouseTimelineSummary(),
    val lastYearSummary: CompassWarehouseTimelineSummary = CompassWarehouseTimelineSummary(),
    val changes: CompassWarehouseTimelineChanges = CompassWarehouseTimelineChanges()
)

/** 各仓销售对比时间轴 */
data class CompassWarehouseTimelineResponse(
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val lastYearStartDate: LocalDate? = null,
    val lastYearEndDate: LocalDate? = null,
    /** 罗盘明细最早日期，前端据此判断是否还能继续向前加载 */
    val earliestDate: LocalDate? = null,
    val days: Int = 0,
    /** 本期日期轴 */
    val dates: List<LocalDate> = emptyList(),
    val warehouses: List<String> = emptyList(),
    val series: List<CompassWarehouseTimelineSeries> = emptyList()
)

/** 货号销售对比：单个周期的指标 */
data class CompassMsnCompareMetrics(
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val avgPrice: BigDecimal = BigDecimal.ZERO,
    val exposureUv: Long = 0,
    val detailUv: Long = 0,
    val cartUv: Long = 0,
    /** 点击率 = 商详UV / 曝光UV，百分比 */
    val clickRate: BigDecimal = BigDecimal.ZERO,
    /** 加购率 = 加购UV / 商详UV，百分比 */
    val cartRate: BigDecimal = BigDecimal.ZERO,
    /** 转化率 = 销量 / 商详UV，百分比 */
    val conversionRate: BigDecimal = BigDecimal.ZERO,
    val activeDays: Int = 0
)

/**
 * 货号销售对比：分段类型
 * - first14：首次上架后 14 天（首次上架时间取罗盘导出字段）
 * - peak14：商品历史销售额最高的连续 14 天
 * - year14：用户所选年份内最近 14 天
 */
enum class CompassMsnCompareSegmentType(val value: String) {
    FIRST_14("first14"),
    PEAK_14("peak14"),
    YEAR_14("year14")
}

/** 货号销售对比：分段内按日指标，用于绘制趋势曲线（缺失日期补 0） */
data class CompassMsnCompareTrendPoint(
    val statDate: LocalDate,
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    /** 当日无销量时为 null */
    val avgPrice: BigDecimal? = null,
    val exposureUv: Long = 0,
    val detailUv: Long = 0,
    val cartUv: Long = 0,
    /** 分母为 0 时为 null */
    val clickRate: BigDecimal? = null,
    val cartRate: BigDecimal? = null,
    val conversionRate: BigDecimal? = null,
    val sold: Boolean = false
)

/** 货号销售对比：一个分段（区间 + 指标） */
data class CompassMsnCompareSegment(
    val type: String = CompassMsnCompareSegmentType.FIRST_14.value,
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    /** 区间天数（含首尾，已按今天截断） */
    val days: Int = 0,
    val metrics: CompassMsnCompareMetrics = CompassMsnCompareMetrics(),
    val trend: List<CompassMsnCompareTrendPoint> = emptyList()
)

/** 货号销售对比请求：货号列表 + 每个货号 year14 分段使用的年份 */
data class CompassMsnCompareRequest(
    val msns: List<String> = emptyList(),
    /** 全局年份，未在 years 中指定年份的货号使用 */
    val year: Int? = null,
    /** 按货号指定年份，key 为货号 */
    val years: Map<String, Int>? = null,
    val warehouses: List<String>? = null
)

/** 货号销售对比：单个货号的三个分段 */
data class CompassMsnCompareItem(
    val msn: String = "",
    val osn: String? = null,
    val productName: String? = null,
    val imageUrl: String? = null,
    val productUrl: String? = null,
    val categoryName: String? = null,
    val warehouse: String? = null,
    /** 首次上架日期（罗盘导出字段，缺失时为最早统计日期） */
    val firstShelfDate: LocalDate? = null,
    /** false 表示导出表没有该货号的首次上架时间，firstShelfDate 是回退的估算值 */
    val firstShelfFromExport: Boolean = true,
    /** 该货号 year14 分段实际使用的年份 */
    val year: Int? = null,
    val segments: List<CompassMsnCompareSegment> = emptyList()
)

/** 货号销售对比响应 */
data class CompassMsnCompareResponse(
    /** 未按货号指定年份时 year14 实际使用的默认年份 */
    val year: Int = 0,
    val items: List<CompassMsnCompareItem> = emptyList()
)

/** 货号销售对比：按货号 + 日聚合，用于计算峰值 14 天与任意区间指标 */
data class CompassMsnDailyRow(
    var msn: String = "",
    var statDate: LocalDate? = null,
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var exposureUv: Long = 0,
    var detailUv: Long = 0,
    var cartUv: Long = 0
)

/** 原始行：款号详情代表货号与商品信息 */
data class CompassOsnMetaRow(
    var msn: String = "",
    var osn: String? = null,
    var productName: String? = null,
    var imageUrl: String? = null,
    var productUrl: String? = null,
    var categoryName: String? = null,
    var msnCount: Int = 1
)

/** 原始行：单品按日汇总 */
data class CompassProductDailyRow(
    var statDate: LocalDate? = null,
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var exposureUv: Long = 0,
    var detailUv: Long = 0,
    var favoriteCount: Long = 0,
    var cartUv: Long = 0,
    var customerCount: Long = 0
)

/** 单品销售详情：单日指标 */
data class CompassProductDailyPoint(
    val statDate: LocalDate? = null,
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val avgPrice: BigDecimal = BigDecimal.ZERO,
    val exposureUv: Long = 0,
    val detailUv: Long = 0,
    val favoriteCount: Long = 0,
    val cartUv: Long = 0,
    val customerCount: Long = 0,
    /** 点击率 = 商详UV / 曝光UV，百分比 */
    val clickRate: BigDecimal = BigDecimal.ZERO,
    /** 成交转化 = 销量 / 商详UV，百分比 */
    val conversionRate: BigDecimal = BigDecimal.ZERO
)

/** 单品销售详情：区间汇总 */
data class CompassProductDailySummary(
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val avgPrice: BigDecimal = BigDecimal.ZERO,
    val exposureUv: Long = 0,
    val detailUv: Long = 0,
    val favoriteCount: Long = 0,
    val cartUv: Long = 0,
    val customerCount: Long = 0,
    val clickRate: BigDecimal = BigDecimal.ZERO,
    val conversionRate: BigDecimal = BigDecimal.ZERO,
    val cartRate: BigDecimal = BigDecimal.ZERO,
    val exposureUvValue: BigDecimal = BigDecimal.ZERO,
    val detailUvValue: BigDecimal = BigDecimal.ZERO,
    val customerPrice: BigDecimal = BigDecimal.ZERO,
    val activeDays: Int = 0
)

/** 单品销售详情：商品信息 + 按日趋势 */
data class CompassProductDailyResponse(
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val msn: String = "",
    val osn: String? = null,
    /** 款号详情时为该款号货号数，货号详情固定为 1 */
    val msnCount: Int = 1,
    val productName: String? = null,
    val imageUrl: String? = null,
    val productUrl: String? = null,
    val categoryName: String? = null,
    val warehouse: String? = null,
    val summary: CompassProductDailySummary = CompassProductDailySummary(),
    val rows: List<CompassProductDailyPoint> = emptyList()
)

/** 拒退分析：区间汇总 */
data class CompassRejectSummary(
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val rejectQty: Long = 0,
    val rejectAmount: BigDecimal = BigDecimal.ZERO,
    /** 拒退率 = 拒退数量 / 销售量，百分比 */
    val rejectRate: BigDecimal = BigDecimal.ZERO,
    /** 拒退金额率 = 拒退金额 / 销售额，百分比 */
    val rejectAmountRate: BigDecimal = BigDecimal.ZERO
)

/** 拒退分析：按日趋势点 */
data class CompassRejectDailyPoint(
    val statDate: LocalDate,
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val rejectQty: Long = 0,
    val rejectAmount: BigDecimal = BigDecimal.ZERO,
    val rejectRate: BigDecimal = BigDecimal.ZERO,
    val rejectAmountRate: BigDecimal = BigDecimal.ZERO
)

/** 拒退分析：单个仓库汇总 */
data class CompassRejectWarehouseItem(
    val warehouse: String = "",
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val rejectQty: Long = 0,
    val rejectAmount: BigDecimal = BigDecimal.ZERO,
    val rejectRate: BigDecimal = BigDecimal.ZERO,
    val rejectAmountRate: BigDecimal = BigDecimal.ZERO
)

/** 拒退分析：货号明细 */
data class CompassRejectMsnItem(
    val msn: String = "",
    val osn: String? = null,
    val productName: String? = null,
    val imageUrl: String? = null,
    val categoryName: String? = null,
    val warehouse: String = "",
    val salesQty: Long = 0,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val rejectQty: Long = 0,
    val rejectAmount: BigDecimal = BigDecimal.ZERO,
    val rejectRate: BigDecimal = BigDecimal.ZERO,
    val rejectAmountRate: BigDecimal = BigDecimal.ZERO
)

/** 拒退分析响应 */
data class CompassRejectAnalysisResponse(
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val days: Int = 0,
    val summary: CompassRejectSummary = CompassRejectSummary(),
    val trend: List<CompassRejectDailyPoint> = emptyList(),
    val byWarehouse: List<CompassRejectWarehouseItem> = emptyList(),
    val topMsns: List<CompassRejectMsnItem> = emptyList()
)

/** 原始行：拒退区间汇总 */
data class CompassRejectTotalsRow(
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var rejectQty: Long = 0,
    var rejectAmount: BigDecimal = BigDecimal.ZERO
)

/** 原始行：拒退按日汇总 */
data class CompassRejectDailyRow(
    var statDate: LocalDate? = null,
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var rejectQty: Long = 0,
    var rejectAmount: BigDecimal = BigDecimal.ZERO
)

/** 原始行：拒退按仓库汇总 */
data class CompassRejectWarehouseRow(
    var warehouse: String = "",
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var rejectQty: Long = 0,
    var rejectAmount: BigDecimal = BigDecimal.ZERO
)

/** 原始行：拒退货号汇总 */
data class CompassRejectMsnRow(
    var msn: String = "",
    var osn: String? = null,
    var productName: String? = null,
    var imageUrl: String? = null,
    var categoryName: String? = null,
    var warehouse: String = "",
    var salesQty: Long = 0,
    var salesAmount: BigDecimal = BigDecimal.ZERO,
    var rejectQty: Long = 0,
    var rejectAmount: BigDecimal = BigDecimal.ZERO
)
