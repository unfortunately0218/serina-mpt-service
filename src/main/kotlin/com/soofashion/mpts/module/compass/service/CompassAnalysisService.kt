package com.soofashion.mpts.module.compass.service

import com.soofashion.mpts.module.compass.dao.CompassAnalysisMapper
import com.soofashion.mpts.module.compass.dao.CompassMsnShelfMapper
import com.soofashion.mpts.module.compass.dao.CompassSummaryMapper
import com.soofashion.mpts.module.compass.dto.CompassAnalysisCategoryOnlineRow
import com.soofashion.mpts.module.compass.dto.CompassAnalysisCategoryRow
import com.soofashion.mpts.module.compass.dto.CompassAnalysisChanges
import com.soofashion.mpts.module.compass.dto.CompassAnalysisDailyRow
import com.soofashion.mpts.module.compass.dto.CompassAnalysisMetrics
import com.soofashion.mpts.module.compass.dto.CompassAnalysisPriceBandRow
import com.soofashion.mpts.module.compass.dto.CompassAnalysisTotalsRow
import com.soofashion.mpts.module.compass.dto.CompassAnalysisTrendPoint
import com.soofashion.mpts.module.compass.dto.CompassCategoryAnalysisItem
import com.soofashion.mpts.module.compass.dto.CompassCategoryAnalysisResponse
import com.soofashion.mpts.module.compass.dto.CompassCategoryDailyTotal
import com.soofashion.mpts.module.compass.dto.CompassCategoryTrendRow
import com.soofashion.mpts.module.compass.dto.CompassCategoryTrendPoint
import com.soofashion.mpts.module.compass.dto.CompassCategoryTrendResponse
import com.soofashion.mpts.module.compass.dto.CompassSupplierAnalysisResponse
import com.soofashion.mpts.module.compass.dto.CompassSupplierUnsetMsnRow
import com.soofashion.mpts.module.compass.dto.CompassOsnMetaRow
import com.soofashion.mpts.module.compass.dto.CompassNewProductAnalysisResponse
import com.soofashion.mpts.module.compass.dto.CompassNewProductCategoryItem
import com.soofashion.mpts.module.compass.dto.CompassNewProductChanges
import com.soofashion.mpts.module.compass.dto.CompassNewProductItem
import com.soofashion.mpts.module.compass.dto.CompassNewProductRow
import com.soofashion.mpts.module.compass.dto.CompassNewProductSummary
import com.soofashion.mpts.module.compass.dto.CompassNewProductTrendPoint
import com.soofashion.mpts.module.compass.dto.CompassMsnCompareItem
import com.soofashion.mpts.module.compass.dto.CompassMsnCompareMetrics
import com.soofashion.mpts.module.compass.dto.CompassMsnCompareResponse
import com.soofashion.mpts.module.compass.dto.CompassMsnCompareSegment
import com.soofashion.mpts.module.compass.dto.CompassMsnCompareSegmentType
import com.soofashion.mpts.module.compass.dto.CompassMsnCompareTrendPoint
import com.soofashion.mpts.module.compass.dto.CompassMsnDailyRow
import com.soofashion.mpts.module.compass.dto.CompassPriceBandAnalysisItem
import com.soofashion.mpts.module.compass.dto.CompassProductAnalysisItem
import com.soofashion.mpts.module.compass.dto.CompassProductAnalysisPage
import com.soofashion.mpts.module.compass.dto.CompassProductDailyPoint
import com.soofashion.mpts.module.compass.dto.CompassProductDailyResponse
import com.soofashion.mpts.module.compass.dto.CompassProductDailySummary
import com.soofashion.mpts.module.compass.dto.CompassRejectAnalysisResponse
import com.soofashion.mpts.module.compass.dto.CompassRejectDailyPoint
import com.soofashion.mpts.module.compass.dto.CompassRejectMsnItem
import com.soofashion.mpts.module.compass.dto.CompassRejectSummary
import com.soofashion.mpts.module.compass.dto.CompassRejectTotalsRow
import com.soofashion.mpts.module.compass.dto.CompassRejectWarehouseItem
import com.soofashion.mpts.module.compass.dto.CompassSalesOverviewResponse
import com.soofashion.mpts.module.compass.dto.CompassWarehouseOnlineDimensionItem
import com.soofashion.mpts.module.compass.dto.CompassWarehouseOnlineItem
import com.soofashion.mpts.module.compass.dto.CompassWarehouseOnlineMsnItem
import com.soofashion.mpts.module.compass.dto.CompassWarehouseOnlineResponse
import com.soofashion.mpts.module.compass.dto.CompassWarehouseDailyRow
import com.soofashion.mpts.module.compass.dto.CompassWarehouseOnlineDailyRow
import com.soofashion.mpts.module.compass.dto.CompassWarehouseRejectDailyRow
import com.soofashion.mpts.module.compass.dto.CompassWarehouseTimelineChanges
import com.soofashion.mpts.module.compass.dto.CompassWarehouseTimelinePoint
import com.soofashion.mpts.module.compass.dto.CompassWarehouseTimelineResponse
import com.soofashion.mpts.module.compass.dto.CompassWarehouseTimelineSeries
import com.soofashion.mpts.module.compass.dto.CompassWarehouseTimelineSummary
import com.soofashion.mpts.module.compass.dto.WarehousePrefixRule
import com.soofashion.mpts.module.ecommerce.service.VipExternalSalesService
import jakarta.annotation.PreDestroy
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 罗盘数据分析：销售总览、三级分类、新品动销率。
 *
 * 全部指标基于 compass_sku_sales 在指定日期区间内聚合；
 * 对比周期支持前一周期（等长区间）、上月同期、去年同期、不对比。
 * 新品口径：默认货号最早统计日期落在所选区间；也可按上新月份统计当月/次月动销。
 */
@Service
class CompassAnalysisService(
    private val mapper: CompassAnalysisMapper,
    private val summaryMapper: CompassSummaryMapper,
    private val summaryService: CompassSummaryService,
    private val warehousePrefixService: WarehousePrefixConfigService,
    private val msnShelfMapper: CompassMsnShelfMapper,
    private val vipExternalSalesService: VipExternalSalesService
) {

    companion object {
        private const val DEFAULT_DAYS = 14
        private const val MAX_RANGE_DAYS = 3700
        private const val DATE_INDEX_MAX_DAYS = 31
        private const val TOP_CATEGORY_LIMIT = 10
        private const val NEW_PRODUCT_LIMIT = 100
        private const val TOP_REJECT_LIMIT = 100
        private const val MAIN_WAREHOUSE = "主仓"
        private const val UNCONFIGURED_WAREHOUSE = "未配置"

        private const val MODE_RANGE = "range"
        private const val MODE_LAUNCH = "launch"
        private const val MODE_NEXT = "next"
        private const val COMPARE_PREV = "prev"
        private const val COMPARE_LAST_MONTH = "lastMonth"
        private const val COMPARE_LAST_YEAR = "lastYear"
        private const val COMPARE_NONE = "none"
        private const val NO_PRICE_BAND = "无成交价"
        private const val PRODUCT_PAGE_MAX_SIZE = 500
        /** 货号销售对比固定为两个货号 */
        private const val MSN_COMPARE_MAX = 2
        /** 货号对比分段长度：首次上架后 / 峰值销售 / 所选年份近 14 天 */
        private const val SEGMENT_DAYS = 14L
        private val PRODUCT_SORT_FIELDS = setOf(
            "salesAmount", "salesQty", "avgPrice", "exposureUv", "detailUv",
            "favoriteCount", "cartUv", "clickRate", "conversionRate", "cartRate",
            "exposureUvValue", "detailUvValue", "customerCount"
        )
        private val HUNDRED = BigDecimal("100")
        private val PRICE_BAND_ORDER = listOf(
            "0-99", "100-199", "200-299", "300-499", "500-799", "800-999", "1000+"
        )
    }

    private val queryExecutor: ExecutorService = Executors.newVirtualThreadPerTaskExecutor()

    /** 供应商汇总短缓存：按汇总表版本失效，避免重复查询期间反复聚合 */
    private data class SupplierRowsCacheEntry(
        val version: Long,
        val cachedAt: Long,
        val rows: List<CompassAnalysisCategoryRow>
    )

    private val supplierRowsCache = java.util.concurrent.ConcurrentHashMap<String, SupplierRowsCacheEntry>()
    private val SUPPLIER_ROWS_TTL_MS = 10 * 60_000L

    @PreDestroy
    fun shutdown() {
        queryExecutor.shutdown()
    }

    private fun <T> asyncQuery(block: () -> T): CompletableFuture<T> =
        CompletableFuture.supplyAsync(block, queryExecutor)

    fun overview(
        days: Int?,
        startDate: LocalDate?,
        endDate: LocalDate?,
        warehouses: List<String>? = null,
        compare: String? = null
    ): CompassSalesOverviewResponse {
        val compareMode = normalizeCompare(compare)
        val range = resolveRange(days, startDate, endDate)
            ?: return CompassSalesOverviewResponse(compareMode = compareMode, days = clampDays(days))
        val filter = resolveWarehouseFilter(warehouses)
        val comparison = comparisonDates(range.start, range.end, compareMode)

        val currentRowFuture = asyncQuery {
            queryTotals(range.start, range.end, range.useDateIndex, filter)
        }
        val prevRowFuture = comparison?.let { (prevStart, prevEnd) ->
            asyncQuery {
                queryTotals(prevStart, prevEnd, range.useDateIndex, filter)
            }
        }
        val dailyFuture = asyncQuery {
            queryDailyRows(range.start, range.end, range.useDateIndex, filter)
        }
        val categoryFuture = asyncQuery {
            queryCategoryRows(range.start, range.end, range.useDateIndex, filter)
        }
        val prevCategoryFuture = comparison?.let { (prevStart, prevEnd) ->
            asyncQuery {
                queryCategoryRows(prevStart, prevEnd, range.useDateIndex, filter)
            }
        }
        val priceBandFuture = asyncQuery {
            queryPriceBandRows(range.start, range.end, range.useDateIndex, filter)
        }

        val current = toMetrics(currentRowFuture.join())
        val previous = prevRowFuture?.join()?.let { toMetrics(it) } ?: CompassAnalysisMetrics()

        val dailyRows = dailyFuture.join()
        val monthlyTrend = isMonthlyTrend(range.start, range.end)
        val trend = if (monthlyTrend) {
            buildMonthlyTrend(dailyRows)
        } else {
            dailyRows.mapNotNull { row ->
                val date = row.statDate ?: return@mapNotNull null
                CompassAnalysisTrendPoint(
                    statDate = date,
                    salesQty = row.salesQty,
                    salesAmount = row.salesAmount,
                    exposureUv = row.exposureUv,
                    detailUv = row.detailUv,
                    customerCount = row.customerCount,
                    clickRate = percent(row.detailUv, row.exposureUv)
                )
            }
        }
        val categories = buildCategoryItems(categoryFuture.join(), prevCategoryFuture?.join().orEmpty())
        val priceBands = buildPriceBands(priceBandFuture.join())

        return CompassSalesOverviewResponse(
            startDate = range.start,
            endDate = range.end,
            prevStartDate = comparison?.first,
            prevEndDate = comparison?.second,
            compareMode = compareMode,
            days = range.days,
            current = current,
            changes = if (comparison == null) CompassAnalysisChanges() else buildChanges(current, previous),
            trendGranularity = if (monthlyTrend) "month" else "day",
            trend = trend,
            topCategories = categories.take(TOP_CATEGORY_LIMIT),
            priceBands = priceBands
        )
    }

    fun categories(
        days: Int?,
        startDate: LocalDate?,
        endDate: LocalDate?,
        warehouses: List<String>? = null,
        compare: String? = null
    ): CompassCategoryAnalysisResponse {
        val compareMode = normalizeCompare(compare)
        val range = resolveRange(days, startDate, endDate)
            ?: return CompassCategoryAnalysisResponse(compareMode = compareMode, days = clampDays(days))
        val filter = resolveWarehouseFilter(warehouses)
        val comparison = comparisonDates(range.start, range.end, compareMode)

        val currentRowFuture = asyncQuery {
            queryTotals(range.start, range.end, range.useDateIndex, filter)
        }
        val prevRowFuture = comparison?.let { (prevStart, prevEnd) ->
            asyncQuery {
                queryTotals(prevStart, prevEnd, range.useDateIndex, filter)
            }
        }
        val categoryFuture = asyncQuery {
            queryCategoryRows(range.start, range.end, range.useDateIndex, filter)
        }
        val prevCategoryFuture = comparison?.let { (prevStart, prevEnd) ->
            asyncQuery {
                queryCategoryRows(prevStart, prevEnd, range.useDateIndex, filter)
            }
        }
        val onlineFuture = asyncQuery {
            queryCategoryOnlineRows(range.start, range.end, range.useDateIndex, filter)
        }

        val onlineRows = onlineFuture.join()
        val onlineByName = onlineRows.filter { it.totalRow == 0 }.associate { it.name to it.onlineMsns }
        val onlineTotal = onlineRows.firstOrNull { it.totalRow == 1 }?.onlineMsns ?: 0

        val current = toMetrics(currentRowFuture.join()).withOnline(onlineTotal)
        val previous = prevRowFuture?.join()?.let { toMetrics(it) } ?: CompassAnalysisMetrics()

        return CompassCategoryAnalysisResponse(
            startDate = range.start,
            endDate = range.end,
            prevStartDate = comparison?.first,
            prevEndDate = comparison?.second,
            compareMode = compareMode,
            days = range.days,
            total = current,
            changes = if (comparison == null) CompassAnalysisChanges() else buildChanges(current, previous),
            categories = buildCategoryItems(
                categoryFuture.join(),
                prevCategoryFuture?.join().orEmpty(),
                onlineByName
            )
        )
    }

    /** 供应商销售分析：供应商 = 商品资料中该货号维护的供应商 */
    fun suppliers(
        days: Int?,
        startDate: LocalDate?,
        endDate: LocalDate?,
        warehouses: List<String>? = null,
        compare: String? = null
    ): CompassSupplierAnalysisResponse {
        val compareMode = normalizeCompare(compare)
        val range = resolveRange(days, startDate, endDate)
            ?: return CompassSupplierAnalysisResponse(compareMode = compareMode, days = clampDays(days))
        val filter = resolveWarehouseFilter(warehouses)
        val comparison = comparisonDates(range.start, range.end, compareMode)

        val currentRowFuture = asyncQuery {
            queryTotals(range.start, range.end, range.useDateIndex, filter)
        }
        val prevRowFuture = comparison?.let { (prevStart, prevEnd) ->
            asyncQuery { queryTotals(prevStart, prevEnd, range.useDateIndex, filter) }
        }
        val supplierFuture = asyncQuery {
            querySupplierRows(range.start, range.end, range.useDateIndex, filter)
        }
        val prevSupplierFuture = comparison?.let { (prevStart, prevEnd) ->
            asyncQuery {
                querySupplierRows(prevStart, prevEnd, range.useDateIndex, filter)
            }
        }

        val current = toMetrics(currentRowFuture.join())
        val previous = prevRowFuture?.join()?.let { toMetrics(it) } ?: CompassAnalysisMetrics()

        return CompassSupplierAnalysisResponse(
            startDate = range.start,
            endDate = range.end,
            prevStartDate = comparison?.first,
            prevEndDate = comparison?.second,
            compareMode = compareMode,
            days = range.days,
            total = current,
            changes = if (comparison == null) CompassAnalysisChanges() else buildChanges(current, previous),
            suppliers = buildCategoryItems(
                supplierFuture.join(),
                prevSupplierFuture?.join().orEmpty()
            )
        )
    }

    /** 「未设置供应商」货号明细：与供应商汇总同一时间窗与分仓口径 */
    fun unsetSupplierMsns(
        days: Int?,
        startDate: LocalDate?,
        endDate: LocalDate?,
        warehouses: List<String>? = null
    ): List<CompassSupplierUnsetMsnRow> {
        val range = resolveRange(days, startDate, endDate) ?: return emptyList()
        val filter = resolveWarehouseFilter(warehouses)
        val rows = if (!summaryService.isMsnDailyReady()) {
            mapper.selectUnsetSupplierMsnRows(
                range.start, range.end, range.useDateIndex, filter.rules, filter.warehouses
            )
        } else {
            summaryMapper.selectUnsetSupplierMsnRows(range.start, range.end, filter.warehouses)
        }
        return rows.map { row ->
            val avgPrice = if (row.salesQty > 0) {
                row.salesAmount.divide(BigDecimal.valueOf(row.salesQty), 2, RoundingMode.HALF_UP)
            } else {
                BigDecimal.ZERO.setScale(2)
            }
            row.copy(avgPrice = avgPrice)
        }
    }

    /** 单个三级分类到日销售趋势 */
    fun categoryTrend(
        days: Int?,
        startDate: LocalDate?,
        endDate: LocalDate?,
        warehouses: List<String>? = null,
        categoryName: String
    ): CompassCategoryTrendResponse {
        val range = resolveRange(days, startDate, endDate)
            ?: return CompassCategoryTrendResponse(categoryName = categoryName)
        val filter = resolveWarehouseFilter(warehouses)
        val name = categoryName.trim().ifBlank { "未分类" }
        val totalByDate = queryCategoryDailyTotals(
            range.start, range.end, range.useDateIndex, filter
        ).associateBy { it.statDate }
        val points = queryCategoryDailyRows(
            range.start, range.end, range.useDateIndex, filter, name
        ).map { point ->
            val dayTotal = totalByDate[point.statDate]
            CompassCategoryTrendPoint(
                statDate = point.statDate,
                salesAmount = point.salesAmount,
                salesQty = point.salesQty,
                salesAmountShare = share(point.salesAmount, dayTotal?.salesAmount ?: BigDecimal.ZERO),
                salesQtyShare = percent(point.salesQty, dayTotal?.salesQty ?: 0)
            )
        }
        return CompassCategoryTrendResponse(
            categoryName = name,
            startDate = range.start,
            endDate = range.end,
            totalAmount = points.fold(BigDecimal.ZERO) { acc, p -> acc + p.salesAmount },
            totalQty = points.sumOf { it.salesQty },
            points = points
        )
    }

    fun newProducts(
        days: Int?,
        startDate: LocalDate?,
        endDate: LocalDate?,
        warehouses: List<String>? = null,
        compare: String? = null,
        mode: String? = null,
        launchMonth: YearMonth? = null
    ): CompassNewProductAnalysisResponse {
        val compareMode = normalizeCompare(compare)
        val productMode = normalizeProductMode(mode)
        val filter = resolveWarehouseFilter(warehouses)
        val windows = resolveProductWindows(productMode, launchMonth, days, startDate, endDate)
            ?: return CompassNewProductAnalysisResponse(
                mode = productMode,
                compareMode = compareMode,
                days = clampDays(days)
            )
        val prevWindows = productComparisonWindows(windows, compareMode)

        val rowsFuture = asyncQuery {
            queryNewProductRows(windows, filter)
        }
        val totalFuture = asyncQuery {
            querySalesAmount(windows.activityStart, windows.activityEnd, windows.useDateIndex, filter)
        }
        val prevRowsFuture = prevWindows?.let { prev ->
            asyncQuery {
                queryNewProductRows(prev, filter)
            }
        }
        val prevTotalFuture = prevWindows?.let { prev ->
            asyncQuery {
                querySalesAmount(prev.activityStart, prev.activityEnd, prev.useDateIndex, filter)
            }
        }

        val rows = rowsFuture.join()
        val summary = buildNewProductSummary(rows, totalFuture.join())
        val previousSummary = prevWindows?.let {
            buildNewProductSummary(prevRowsFuture!!.join(), prevTotalFuture!!.join())
        }

        return CompassNewProductAnalysisResponse(
            mode = productMode,
            launchMonth = windows.launchMonth?.toString(),
            startDate = windows.activityStart,
            endDate = windows.activityEnd,
            cohortStartDate = windows.cohortStart,
            cohortEndDate = windows.cohortEnd,
            prevStartDate = prevWindows?.activityStart,
            prevEndDate = prevWindows?.activityEnd,
            compareMode = compareMode,
            days = windows.days,
            summary = summary,
            changes = previousSummary?.let { buildNewProductChanges(summary, it) }
                ?: CompassNewProductChanges(),
            trend = buildNewProductTrend(rows),
            categories = buildNewProductCategories(rows),
            products = buildNewProductItems(rows)
        )
    }

    /**
     * 各仓在线货号分析（单日快照，货号维度）。
     *
     * 在线口径：所选单日在货号销售明细（compass_sku_sales）中商品状态为「上架」的货号，
     * 每个货号计一次；涉及款号按款号去重。
     * 动销口径：同一批在线货号中，所选单日报表销量大于 0 的货号，即当日动销。
     * 价格段：按货号最近一个有销量的统计日的成交均价划分，无成交记录归入「无成交价」。
     */
    fun warehouseOnline(
        date: LocalDate?,
        warehouses: List<String>? = null
    ): CompassWarehouseOnlineResponse {
        val statDate = date ?: mapper.selectMaxStatDate()
            ?: return CompassWarehouseOnlineResponse()
        val filter = resolveWarehouseFilterAll(warehouses)
        val monthStart = statDate.withDayOfMonth(1)

        val msnFuture = asyncQuery {
            mapper.selectOnlineMsnRows(statDate, filter.rules, filter.warehouses)
        }
        val priceFuture = asyncQuery {
            mapper.selectLatestMsnPrices(statDate)
        }
        val monthNewFuture = asyncQuery {
            mapper.selectMonthNewMsns(monthStart, statDate)
        }

        val msnRows = msnFuture.join()
        val prices = priceFuture.join().associate { it.msn to it.price }
        val monthNewMsns = monthNewFuture.join().toHashSet()

        val warehouseMap = LinkedHashMap<String, MsnAccumulator>()
        val categoryMap = LinkedHashMap<Pair<String, String>, Int>()
        val priceBandMap = LinkedHashMap<Pair<String, String>, Int>()

        msnRows.forEach { row ->
            val isNew = row.msn in monthNewMsns
            val hasSales = (row.salesQty ?: BigDecimal.ZERO).signum() > 0
            warehouseMap.getOrPut(row.warehouseName) { MsnAccumulator() }
                .add(row.msn, row.osn, isNew, hasSales)
            val category = normalizeCategory(row.categoryName)
            categoryMap.merge(row.warehouseName to category, 1, Int::plus)
            val priceBand = priceBandLabel(prices[row.msn])
            priceBandMap.merge(row.warehouseName to priceBand, 1, Int::plus)
        }

        val warehouseOrder = availableWarehouses()
            .withIndex()
            .associate { (index, name) -> name to index }
        fun orderOf(name: String): Int = warehouseOrder[name] ?: Int.MAX_VALUE

        val totalMsns = msnRows.size

        val byWarehouse = warehouseMap.entries
            .sortedWith(compareBy({ orderOf(it.key) }, { it.key }))
            .map { (warehouse, acc) ->
                CompassWarehouseOnlineItem(
                    warehouse = warehouse,
                    onlineMsns = acc.msns.size,
                    styleCount = acc.osns.size,
                    msnShare = share(acc.msns.size.toBigDecimal(), totalMsns.toBigDecimal()),
                    activeMsns = acc.activeMsns.size,
                    activeRate = share(acc.activeMsns.size.toBigDecimal(), acc.msns.size.toBigDecimal()),
                    monthNewMsns = acc.newMsns.size,
                    monthNewShare = share(acc.newMsns.size.toBigDecimal(), acc.msns.size.toBigDecimal())
                )
            }

        val byCategory = categoryMap.entries
            .map { (key, count) ->
                val whTotal = warehouseMap[key.first]?.msns?.size ?: 0
                CompassWarehouseOnlineDimensionItem(
                    warehouse = key.first,
                    name = key.second,
                    onlineMsns = count,
                    msnShare = share(count.toBigDecimal(), whTotal.toBigDecimal())
                )
            }
            .sortedWith(
                compareBy(
                    { orderOf(it.warehouse) },
                    { -it.onlineMsns },
                    { it.name }
                )
            )

        val bandOrder = (PRICE_BAND_ORDER + NO_PRICE_BAND)
            .withIndex()
            .associate { (index, name) -> name to index }
        val byPriceBand = priceBandMap.entries
            .map { (key, count) ->
                val whTotal = warehouseMap[key.first]?.msns?.size ?: 0
                CompassWarehouseOnlineDimensionItem(
                    warehouse = key.first,
                    name = key.second,
                    onlineMsns = count,
                    msnShare = share(count.toBigDecimal(), whTotal.toBigDecimal())
                )
            }
            .sortedWith(
                compareBy(
                    { orderOf(it.warehouse) },
                    { bandOrder[it.name] ?: Int.MAX_VALUE },
                    { it.name }
                )
            )

        val summaryAcc = MsnAccumulator()
        msnRows.forEach {
            summaryAcc.add(
                it.msn,
                it.osn,
                it.msn in monthNewMsns,
                (it.salesQty ?: BigDecimal.ZERO).signum() > 0
            )
        }
        val summary = CompassWarehouseOnlineItem(
            warehouse = "合计",
            onlineMsns = summaryAcc.msns.size,
            styleCount = summaryAcc.osns.size,
            msnShare = HUNDRED,
            activeMsns = summaryAcc.activeMsns.size,
            activeRate = share(
                summaryAcc.activeMsns.size.toBigDecimal(), summaryAcc.msns.size.toBigDecimal()
            ),
            monthNewMsns = summaryAcc.newMsns.size,
            monthNewShare = share(
                summaryAcc.newMsns.size.toBigDecimal(), summaryAcc.msns.size.toBigDecimal()
            )
        )

        val byMsn = msnRows
            .map { row ->
                CompassWarehouseOnlineMsnItem(
                    warehouse = row.warehouseName,
                    msn = row.msn,
                    osn = row.osn,
                    categoryName = normalizeCategory(row.categoryName),
                    priceBand = priceBandLabel(prices[row.msn]),
                    isActive = (row.salesQty ?: BigDecimal.ZERO).signum() > 0,
                    salesQty = row.salesQty ?: BigDecimal.ZERO
                )
            }
            .sortedWith(
                compareBy(
                    { orderOf(it.warehouse) },
                    { it.osn },
                    { it.msn }
                )
            )

        return CompassWarehouseOnlineResponse(
            statDate = statDate,
            warehouses = byWarehouse.map { it.warehouse },
            summary = summary,
            byWarehouse = byWarehouse,
            byCategory = byCategory,
            byPriceBand = byPriceBand,
            byMsn = byMsn
        )
    }

    /**
     * 各仓销售对比时间轴：按日对比各仓销售额、销量、在线货号/款号与点击率，并附去年同期。
     *
     * 销售与流量取预聚合日表（未就绪时回退明细）；在线货号/款号为每日「上架」快照去重数，
     * 区间汇总按日均展示。去年同期按每个本期日期的「去年同日」对齐，便于逐日横向对比。
     */
    fun warehouseTimeline(
        days: Int?,
        startDate: LocalDate?,
        endDate: LocalDate?,
        warehouses: List<String>? = null
    ): CompassWarehouseTimelineResponse {
        val range = timelineRange(days, startDate, endDate)
            ?: return CompassWarehouseTimelineResponse()
        val filter = resolveWarehouseFilterAll(warehouses)
        val useDateIndex = range.days <= DATE_INDEX_MAX_DAYS
        val lastStart = range.start.minusYears(1)
        val lastEnd = range.end.minusYears(1)

        val currentSalesFuture = asyncQuery {
            loadWarehouseDaily(range.start, range.end, useDateIndex, filter)
        }
        val lastSalesFuture = asyncQuery {
            loadWarehouseDaily(lastStart, lastEnd, useDateIndex, filter)
        }
        val currentOnlineFuture = asyncQuery {
            mapper.selectWarehouseOnlineDailyRows(
                range.start, range.end, useDateIndex, filter.rules, filter.warehouses
            )
        }
        val lastOnlineFuture = asyncQuery {
            mapper.selectWarehouseOnlineDailyRows(
                lastStart, lastEnd, useDateIndex, filter.rules, filter.warehouses
            )
        }
        val currentRejectFuture = asyncQuery {
            mapper.selectWarehouseRejectDailyRows(
                range.start, range.end, useDateIndex, filter.rules, filter.warehouses
            )
        }
        val lastRejectFuture = asyncQuery {
            mapper.selectWarehouseRejectDailyRows(
                lastStart, lastEnd, useDateIndex, filter.rules, filter.warehouses
            )
        }

        val currentPoints = mergeTimelinePoints(
            currentSalesFuture.join(),
            currentOnlineFuture.join(),
            currentRejectFuture.join()
        )
        val lastPoints = mergeTimelinePoints(
            lastSalesFuture.join(),
            lastOnlineFuture.join(),
            lastRejectFuture.join()
        )

        val dates = generateSequence(range.start) { it.plusDays(1) }.take(range.days).toList()
        val names = resolveTimelineWarehouseNames(
            filter,
            currentPoints.keys.map { it.second } + lastPoints.keys.map { it.second }
        )
        val series = names.map { warehouse ->
            val current = dates.map { date ->
                currentPoints[date to warehouse] ?: CompassWarehouseTimelinePoint(statDate = date)
            }
            val lastYear = dates.map { date ->
                val lastDate = date.minusYears(1)
                lastPoints[lastDate to warehouse]
                    ?: CompassWarehouseTimelinePoint(statDate = lastDate)
            }
            val currentSummary = summarizeTimeline(current, range.days)
            val lastYearSummary = summarizeTimeline(lastYear, range.days)
            CompassWarehouseTimelineSeries(
                warehouse = warehouse,
                current = current,
                lastYear = lastYear,
                currentSummary = currentSummary,
                lastYearSummary = lastYearSummary,
                changes = CompassWarehouseTimelineChanges(
                    salesQty = change(
                        currentSummary.salesQty.toBigDecimal(),
                        lastYearSummary.salesQty.toBigDecimal()
                    ),
                    salesAmount = change(currentSummary.salesAmount, lastYearSummary.salesAmount),
                    onlineMsns = change(
                        currentSummary.onlineMsns.toBigDecimal(),
                        lastYearSummary.onlineMsns.toBigDecimal()
                    ),
                    onlineStyles = change(
                        currentSummary.onlineStyles.toBigDecimal(),
                        lastYearSummary.onlineStyles.toBigDecimal()
                    ),
                    clickRate = change(currentSummary.clickRate, lastYearSummary.clickRate),
                    cartRate = change(currentSummary.cartRate, lastYearSummary.cartRate),
                    conversionRate = change(
                        currentSummary.conversionRate, lastYearSummary.conversionRate
                    ),
                    exposureValue = change(
                        currentSummary.exposureValue, lastYearSummary.exposureValue
                    ),
                    detailValue = change(currentSummary.detailValue, lastYearSummary.detailValue),
                    rejectRate = change(currentSummary.rejectRate, lastYearSummary.rejectRate)
                )
            )
        }

        // 未显式选择仓库时，剔除区间内（含去年同期）完全没有数据的仓库，例如未匹配前缀的「未配置」
        val visibleSeries = if (filter.warehouses.isNotEmpty()) {
            series
        } else {
            series.filter { it.hasTimelineData() }
        }

        return CompassWarehouseTimelineResponse(
            startDate = range.start,
            endDate = range.end,
            lastYearStartDate = lastStart,
            lastYearEndDate = lastEnd,
            earliestDate = mapper.selectMinStatDate(),
            days = range.days,
            dates = dates,
            warehouses = visibleSeries.map { it.warehouse },
            series = visibleSeries
        )
    }

    private fun CompassWarehouseTimelineSeries.hasTimelineData(): Boolean {
        fun hasData(summary: CompassWarehouseTimelineSummary): Boolean =
            summary.salesQty > 0 || summary.salesAmount.signum() > 0 ||
                summary.onlineMsns > 0 || summary.onlineStyles > 0 ||
                summary.exposureUv > 0 || summary.detailUv > 0
        return hasData(currentSummary) || hasData(lastYearSummary)
    }

    private fun loadWarehouseDaily(
        startDate: LocalDate,
        endDate: LocalDate,
        useDateIndex: Boolean,
        filter: WarehouseFilter
    ): List<CompassWarehouseDailyRow> =
        if (summaryService.isReady()) {
            summaryMapper.selectWarehouseDailyRows(startDate, endDate, filter.warehouses)
        } else {
            mapper.selectWarehouseDailyRawRows(
                startDate, endDate, useDateIndex, filter.rules, filter.warehouses
            )
        }

    private fun mergeTimelinePoints(
        salesRows: List<CompassWarehouseDailyRow>,
        onlineRows: List<CompassWarehouseOnlineDailyRow>,
        rejectRows: List<CompassWarehouseRejectDailyRow>
    ): Map<Pair<LocalDate, String>, CompassWarehouseTimelinePoint> {
        val points = HashMap<Pair<LocalDate, String>, CompassWarehouseTimelinePoint>()
        salesRows.forEach { row ->
            val date = row.statDate ?: return@forEach
            val key = date to row.warehouse
            points[key] = (points[key] ?: CompassWarehouseTimelinePoint(statDate = date)).copy(
                salesQty = row.salesQty,
                salesAmount = row.salesAmount,
                exposureUv = row.exposureUv,
                detailUv = row.detailUv,
                cartUv = row.cartUv,
                customerCount = row.customerCount,
                clickRate = percent(row.detailUv, row.exposureUv),
                cartRate = percent(row.cartUv, row.detailUv),
                conversionRate = percent(row.customerCount, row.detailUv),
                exposureValue = ratio(row.salesAmount, BigDecimal.valueOf(row.exposureUv)),
                detailValue = ratio(row.salesAmount, BigDecimal.valueOf(row.detailUv))
            )
        }
        onlineRows.forEach { row ->
            val date = row.statDate ?: return@forEach
            val key = date to row.warehouse
            points[key] = (points[key] ?: CompassWarehouseTimelinePoint(statDate = date)).copy(
                onlineMsns = row.onlineMsns,
                onlineStyles = row.onlineStyles
            )
        }
        rejectRows.forEach { row ->
            val date = row.statDate ?: return@forEach
            val key = date to row.warehouse
            val point = points[key] ?: CompassWarehouseTimelinePoint(statDate = date)
            points[key] = point.copy(
                rejectQty = row.rejectQty,
                rejectRate = percent(row.rejectQty, point.salesQty)
            )
        }
        return points
    }

    /** 时间轴区间汇总：销售/流量累加；在线货号/款号为日均，比率按区间总量重算。 */
    private fun summarizeTimeline(
        points: List<CompassWarehouseTimelinePoint>,
        days: Int
    ): CompassWarehouseTimelineSummary {
        val exposureUv = points.sumOf { it.exposureUv }
        val detailUv = points.sumOf { it.detailUv }
        val cartUv = points.sumOf { it.cartUv }
        val customerCount = points.sumOf { it.customerCount }
        val rejectQty = points.sumOf { it.rejectQty }
        val salesQty = points.sumOf { it.salesQty }
        val salesAmount = points.fold(BigDecimal.ZERO) { acc, point -> acc + point.salesAmount }
        val dayCount = days.coerceAtLeast(1)
        val avgMsns = BigDecimal.valueOf(points.sumOf { it.onlineMsns }.toLong())
            .divide(BigDecimal.valueOf(dayCount.toLong()), 0, RoundingMode.HALF_UP).toInt()
        val avgStyles = BigDecimal.valueOf(points.sumOf { it.onlineStyles }.toLong())
            .divide(BigDecimal.valueOf(dayCount.toLong()), 0, RoundingMode.HALF_UP).toInt()
        return CompassWarehouseTimelineSummary(
            salesQty = salesQty,
            salesAmount = salesAmount,
            onlineMsns = avgMsns,
            onlineStyles = avgStyles,
            exposureUv = exposureUv,
            detailUv = detailUv,
            cartUv = cartUv,
            customerCount = customerCount,
            rejectQty = rejectQty,
            clickRate = percent(detailUv, exposureUv),
            cartRate = percent(cartUv, detailUv),
            conversionRate = percent(customerCount, detailUv),
            exposureValue = ratio(salesAmount, BigDecimal.valueOf(exposureUv)),
            detailValue = ratio(salesAmount, BigDecimal.valueOf(detailUv)),
            rejectRate = percent(rejectQty, salesQty)
        )
    }

    /** 时间轴仓库顺序：显式选择时按所选仓库；全部时取已配置仓库并补充数据中出现的仓库。 */
    private fun resolveTimelineWarehouseNames(
        filter: WarehouseFilter,
        dataWarehouses: List<String>
    ): List<String> {
        val names = if (filter.warehouses.isNotEmpty()) {
            filter.warehouses
        } else {
            (availableWarehouses() + dataWarehouses.filter { it.isNotBlank() }).distinct()
        }
        return names.sortedWith(compareBy({ warehouseOrder(it) }, { it }))
    }

    /**
     * 拒退分析：拒退数量/金额取自导入明细，拒退率 = 拒退数量 / 销售量，
     * 拒退金额率 = 拒退金额 / 销售额。按日、分仓、Top 货号拆解；
     * 货号排名剔除日均销售量低于 1 件的货号。
     */
    fun rejectAnalysis(
        days: Int?,
        startDate: LocalDate?,
        endDate: LocalDate?,
        warehouses: List<String>? = null
    ): CompassRejectAnalysisResponse {
        val range = resolveRange(days, startDate, endDate)
            ?: return CompassRejectAnalysisResponse()
        val filter = resolveWarehouseFilterAll(warehouses)
        val useDateIndex = range.days <= DATE_INDEX_MAX_DAYS

        val totals = mapper.selectRejectTotals(
            range.start, range.end, useDateIndex, filter.rules, filter.warehouses
        )
        val dailyRows = mapper.selectRejectDailyRows(
            range.start, range.end, useDateIndex, filter.rules, filter.warehouses
        )
        val warehouseRows = mapper.selectRejectWarehouseRows(
            range.start, range.end, useDateIndex, filter.rules, filter.warehouses
        )
        val msnRows = mapper.selectRejectMsnRows(
            range.start, range.end, useDateIndex, filter.rules, filter.warehouses,
            BigDecimal.valueOf(range.days.toLong()), TOP_REJECT_LIMIT
        )

        val dates = generateSequence(range.start) { it.plusDays(1) }.take(range.days).toList()
        val dailyByDate = dailyRows.associateBy { it.statDate }
        // 站外销售已并入唯品主仓：未筛选仓库或显式选中主仓时才参与统计
        val includeExternal = filter.warehouses.isEmpty() ||
            CompassSummaryService.VIP_EXTERNAL_WAREHOUSE in filter.warehouses
        val externalDaily = if (includeExternal) {
            vipExternalSalesService.dailyTotals(range.start, range.end)
        } else {
            emptyList()
        }
        val externalByDate = externalDaily.associateBy { it.statDate }
        val externalMsns = if (includeExternal) {
            vipExternalSalesService.rejectMsns(range.start, range.end, TOP_REJECT_LIMIT)
        } else {
            emptyList()
        }
        val extSalesQty = externalDaily.sumOf { it.salesQty }
        val extSalesAmount = externalDaily.fold(BigDecimal.ZERO) { acc, row -> acc + row.salesAmount }
        val extRejectQty = externalDaily.sumOf { it.rejectQty }
        val extRejectAmount = externalDaily.fold(BigDecimal.ZERO) { acc, row -> acc + row.rejectAmount }
        val externalTotals = CompassRejectTotalsRow(
            salesQty = extSalesQty,
            salesAmount = extSalesAmount,
            rejectQty = extRejectQty,
            rejectAmount = extRejectAmount
        )
        val trend = dates.map { date ->
            val row = dailyByDate[date]
            val ext = externalByDate[date]
            val salesQty = (row?.salesQty ?: 0) + (ext?.salesQty ?: 0)
            val salesAmount = (row?.salesAmount ?: BigDecimal.ZERO) + (ext?.salesAmount ?: BigDecimal.ZERO)
            val rejectQty = (row?.rejectQty ?: 0) + (ext?.rejectQty ?: 0)
            val rejectAmount = (row?.rejectAmount ?: BigDecimal.ZERO) + (ext?.rejectAmount ?: BigDecimal.ZERO)
            CompassRejectDailyPoint(
                statDate = date,
                salesQty = salesQty,
                salesAmount = salesAmount,
                rejectQty = rejectQty,
                rejectAmount = rejectAmount,
                rejectRate = percent(rejectQty, salesQty),
                rejectAmountRate = share(rejectAmount, salesAmount)
            )
        }

        val topMsns = (
            msnRows.map { row ->
                CompassRejectMsnItem(
                    msn = row.msn,
                    osn = row.osn,
                    productName = row.productName,
                    imageUrl = row.imageUrl,
                    categoryName = row.categoryName,
                    warehouse = row.warehouse,
                    salesQty = row.salesQty,
                    salesAmount = row.salesAmount,
                    rejectQty = row.rejectQty,
                    rejectAmount = row.rejectAmount,
                    rejectRate = percent(row.rejectQty, row.salesQty),
                    rejectAmountRate = share(row.rejectAmount, row.salesAmount)
                )
            } + externalMsns.map { row ->
                CompassRejectMsnItem(
                    msn = row.msn,
                    osn = "",
                    productName = row.productName,
                    imageUrl = null,
                    categoryName = row.categoryName,
                    warehouse = CompassSummaryService.VIP_EXTERNAL_WAREHOUSE,
                    salesQty = row.salesQty,
                    salesAmount = row.salesAmount,
                    rejectQty = row.rejectQty,
                    rejectAmount = row.rejectAmount,
                    rejectRate = percent(row.rejectQty, row.salesQty),
                    rejectAmountRate = share(row.rejectAmount, row.salesAmount)
                )
            }
        ).groupBy { it.msn }.map { (_, items) ->
            val first = items.first()
            val salesQty = items.sumOf { it.salesQty }
            val salesAmount = items.fold(BigDecimal.ZERO) { acc, item -> acc + item.salesAmount }
            val rejectQty = items.sumOf { it.rejectQty }
            val rejectAmount = items.fold(BigDecimal.ZERO) { acc, item -> acc + item.rejectAmount }
            first.copy(
                salesQty = salesQty,
                salesAmount = salesAmount,
                rejectQty = rejectQty,
                rejectAmount = rejectAmount,
                rejectRate = percent(rejectQty, salesQty),
                rejectAmountRate = share(rejectAmount, salesAmount)
            )
        }.sortedWith(compareByDescending<CompassRejectMsnItem> { it.rejectQty }
            .thenByDescending { it.rejectAmount })
            .take(TOP_REJECT_LIMIT)

        val byWarehouse = warehouseRows.map { row ->
            CompassRejectWarehouseItem(
                warehouse = row.warehouse,
                salesQty = row.salesQty,
                salesAmount = row.salesAmount,
                rejectQty = row.rejectQty,
                rejectAmount = row.rejectAmount,
                rejectRate = percent(row.rejectQty, row.salesQty),
                rejectAmountRate = share(row.rejectAmount, row.salesAmount)
            )
        }.let { rows ->
            if (!includeExternal) {
                rows
            } else {
                val externalWarehouse = CompassSummaryService.VIP_EXTERNAL_WAREHOUSE
                val externalRow = CompassRejectWarehouseItem(
                    warehouse = externalWarehouse,
                    salesQty = extSalesQty,
                    salesAmount = extSalesAmount,
                    rejectQty = extRejectQty,
                    rejectAmount = extRejectAmount,
                    rejectRate = percent(extRejectQty, extSalesQty),
                    rejectAmountRate = share(extRejectAmount, extSalesAmount)
                )
                val index = rows.indexOfFirst { it.warehouse == externalWarehouse }
                if (index >= 0) {
                    rows.mapIndexed { i, item ->
                        if (i != index) {
                            item
                        } else {
                            val salesQty = item.salesQty + externalRow.salesQty
                            val salesAmount = item.salesAmount + externalRow.salesAmount
                            val rejectQty = item.rejectQty + externalRow.rejectQty
                            val rejectAmount = item.rejectAmount + externalRow.rejectAmount
                            item.copy(
                                salesQty = salesQty,
                                salesAmount = salesAmount,
                                rejectQty = rejectQty,
                                rejectAmount = rejectAmount,
                                rejectRate = percent(rejectQty, salesQty),
                                rejectAmountRate = share(rejectAmount, salesAmount)
                            )
                        }
                    }
                } else {
                    rows + externalRow
                }
            }
        }

        return CompassRejectAnalysisResponse(
            startDate = range.start,
            endDate = range.end,
            days = range.days,
            summary = CompassRejectSummary(
                salesQty = totals.salesQty + externalTotals.salesQty,
                salesAmount = totals.salesAmount + externalTotals.salesAmount,
                rejectQty = totals.rejectQty + externalTotals.rejectQty,
                rejectAmount = totals.rejectAmount + externalTotals.rejectAmount,
                rejectRate = percent(totals.rejectQty + externalTotals.rejectQty, totals.salesQty + externalTotals.salesQty),
                rejectAmountRate = share(totals.rejectAmount + externalTotals.rejectAmount, totals.salesAmount + externalTotals.salesAmount)
            ),
            trend = trend,
            byWarehouse = byWarehouse,
            topMsns = topMsns
        )
    }

    /**
     * 单品分析（分页）：区间内按货号（granularity=msn）或款号（granularity=osn）聚合。
     * 款号粒度先按货号聚合再合并，避免对明细表按款号回表聚合。
     * 关键词匹配货号/款号/商品名；仓库按款号前缀规则过滤，为空即全部仓库。
     */
    fun products(
        days: Int?,
        startDate: LocalDate?,
        endDate: LocalDate?,
        warehouses: List<String>? = null,
        categories: List<String>? = null,
        keyword: String? = null,
        msns: List<String>? = null,
        osns: List<String>? = null,
        granularity: String? = null,
        sortBy: String? = null,
        sortOrder: String? = null,
        pageNum: Long = 1,
        pageSize: Long = 20
    ): CompassProductAnalysisPage {
        val page = pageNum.coerceAtLeast(1)
        val size = pageSize.coerceIn(1, PRODUCT_PAGE_MAX_SIZE.toLong())
        val grain = if (granularity?.trim()?.equals("osn", ignoreCase = true) == true) "osn" else "msn"
        val range = resolveRange(days, startDate, endDate)
            ?: return CompassProductAnalysisPage(pageNum = page, pageSize = size, granularity = grain)
        val filter = resolveWarehouseFilter(warehouses)
        val cats = categories.orEmpty()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .takeIf { it.isNotEmpty() }
        val sort = sortBy?.trim()?.takeIf { it in PRODUCT_SORT_FIELDS } ?: "salesAmount"
        val order = if (sortOrder?.trim()?.equals("asc", ignoreCase = true) == true) "asc" else "desc"
        val kw = keyword?.trim()?.takeIf { it.isNotEmpty() }
        val msnFilter = normalizeList(msns)
        val osnFilter = normalizeList(osns)
        val hasBatch = msnFilter != null || osnFilter != null

        if (grain == "osn") {
            val (total, rows) = buildOsnProducts(range, filter, cats, kw, msnFilter, osnFilter, sort, order, page, size)
            return CompassProductAnalysisPage(
                startDate = range.start,
                endDate = range.end,
                granularity = grain,
                pageNum = page,
                pageSize = size,
                total = total,
                rows = rows
            )
        }

        val total = mapper.countProductRows(
            range.start, range.end, range.useDateIndex, filter.rules, filter.warehouses, cats, kw,
            msnFilter, osnFilter
        )
        val offset = (page - 1) * size
        val rows = if (kw == null && !hasBatch) {
            // 无关键词时先走覆盖索引聚合，再按当前页货号回查商品信息，全年区间可显著减少回表
            val aggRows = mapper.selectProductAggRows(
                range.start, range.end, range.useDateIndex, filter.rules, filter.warehouses,
                cats, sort, order, offset, size
            )
            val metaMap = if (aggRows.isEmpty()) emptyMap() else mapper
                .selectProductMetaRows(range.start, range.end, aggRows.map { it.msn })
                .associateBy { it.msn }
            aggRows.map { row ->
                val meta = metaMap[row.msn]
                toProductItem(
                    msn = row.msn,
                    osn = meta?.osn,
                    productName = meta?.productName,
                    imageUrl = meta?.imageUrl,
                    productUrl = meta?.productUrl,
                    categoryName = meta?.categoryName,
                    warehouse = warehouseOf(row.msn, filter.rules),
                    salesQty = row.salesQty,
                    salesAmount = row.salesAmount,
                    exposureUv = row.exposureUv,
                    detailUv = row.detailUv,
                    favoriteCount = row.favoriteCount,
                    cartUv = row.cartUv,
                    customerCount = row.customerCount,
                    activeDays = row.activeDays
                )
            }
        } else {
            mapper.selectProductRows(
                range.start, range.end, range.useDateIndex, filter.rules, filter.warehouses,
                cats, kw, msnFilter, osnFilter, sort, order, offset, size
            ).map { row ->
                toProductItem(
                    msn = row.msn,
                    osn = row.osn,
                    productName = row.productName,
                    imageUrl = row.imageUrl,
                    productUrl = row.productUrl,
                    categoryName = row.categoryName,
                    warehouse = row.warehouse,
                    salesQty = row.salesQty,
                    salesAmount = row.salesAmount,
                    exposureUv = row.exposureUv,
                    detailUv = row.detailUv,
                    favoriteCount = row.favoriteCount,
                    cartUv = row.cartUv,
                    customerCount = row.customerCount,
                    activeDays = row.activeDays
                )
            }
        }

        return CompassProductAnalysisPage(
            startDate = range.start,
            endDate = range.end,
            granularity = grain,
            pageNum = page,
            pageSize = size,
            total = total,
            rows = rows
        )
    }

    /**
     * 单品销售详情：指定货号（优先）或款号在区间内的按日趋势与区间汇总。
     * 商品信息不限日期回查，历史货号即使区间内无销售也能展示款号/名称/图片。
     */
    fun productDaily(
        days: Int?,
        startDate: LocalDate?,
        endDate: LocalDate?,
        msn: String?,
        osn: String?,
        warehouses: List<String>?
    ): CompassProductDailyResponse {
        val range = resolveRange(days, startDate, endDate)
            ?: throw IllegalArgumentException("暂无罗盘销售数据")
        val code = msn?.trim()?.takeIf { it.isNotEmpty() }
        val style = osn?.trim()?.takeIf { it.isNotEmpty() }
        require(code != null || style != null) { "请指定货号或款号" }
        val filter = resolveWarehouseFilter(warehouses)
        val rows = mapper.selectProductDailyRows(
            range.start, range.end, filter.rules, filter.warehouses, code, style
        ).map { row ->
            CompassProductDailyPoint(
                statDate = row.statDate,
                salesQty = row.salesQty,
                salesAmount = row.salesAmount,
                avgPrice = ratio(row.salesAmount, BigDecimal.valueOf(row.salesQty)),
                exposureUv = row.exposureUv,
                detailUv = row.detailUv,
                favoriteCount = row.favoriteCount,
                cartUv = row.cartUv,
                customerCount = row.customerCount,
                clickRate = percent(row.detailUv, row.exposureUv),
                conversionRate = percent(row.salesQty, row.detailUv)
            )
        }
        val meta = if (code != null) {
            mapper.selectMsnMetaRows(listOf(code)).firstOrNull()?.let {
                CompassOsnMetaRow(
                    msn = it.msn,
                    osn = it.osn,
                    productName = it.productName,
                    imageUrl = it.imageUrl,
                    productUrl = it.productUrl,
                    categoryName = it.categoryName,
                    msnCount = 1
                )
            }
        } else {
            mapper.selectOsnMetaRow(style!!)
        }
        val totalQty = rows.sumOf { it.salesQty }
        val totalAmount = rows.fold(BigDecimal.ZERO) { acc, row -> acc.add(row.salesAmount) }
        val totalExposure = rows.sumOf { it.exposureUv }
        val totalDetail = rows.sumOf { it.detailUv }
        val totalFavorite = rows.sumOf { it.favoriteCount }
        val totalCart = rows.sumOf { it.cartUv }
        val totalCustomer = rows.sumOf { it.customerCount }
        val summary = CompassProductDailySummary(
            salesQty = totalQty,
            salesAmount = totalAmount,
            avgPrice = ratio(totalAmount, BigDecimal.valueOf(totalQty)),
            exposureUv = totalExposure,
            detailUv = totalDetail,
            favoriteCount = totalFavorite,
            cartUv = totalCart,
            customerCount = totalCustomer,
            clickRate = percent(totalDetail, totalExposure),
            conversionRate = percent(totalQty, totalDetail),
            cartRate = percent(totalCart, totalDetail),
            exposureUvValue = ratio(totalAmount, BigDecimal.valueOf(totalExposure)),
            detailUvValue = ratio(totalAmount, BigDecimal.valueOf(totalDetail)),
            customerPrice = ratio(totalAmount, BigDecimal.valueOf(totalCustomer)),
            activeDays = rows.count { it.salesQty > 0 }
        )
        val resolvedMsn = meta?.msn ?: code.orEmpty()
        return CompassProductDailyResponse(
            startDate = range.start,
            endDate = range.end,
            msn = resolvedMsn,
            osn = meta?.osn ?: style,
            msnCount = meta?.msnCount ?: 1,
            productName = meta?.productName,
            imageUrl = meta?.imageUrl,
            productUrl = meta?.productUrl,
            categoryName = meta?.categoryName,
            warehouse = resolvedMsn.takeIf { it.isNotEmpty() }?.let { warehouseOf(it, filter.rules) },
            summary = summary,
            rows = rows
        )
    }

    /**
     * 货号销售对比：不再由用户选择时间，按生命周期固定三段对比：
     * 1. 首次上架后 14 天（首次上架时间取罗盘导出字段，缺失时回退最早统计日期）
     * 2. 商品峰值销售 14 天（历史销售额最高的连续 14 天）
     * 3. 货号所选年份内最近 14 天（years 按货号指定，未指定时用 year 或今年）
     */
    fun msnCompare(
        msns: List<String>,
        year: Int? = null,
        years: Map<String, Int>? = null,
        warehouses: List<String>? = null
    ): CompassMsnCompareResponse {
        val codes = msns.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        require(codes.size == MSN_COMPARE_MAX) { "货号销售对比需要正好 $MSN_COMPARE_MAX 个货号" }

        val filter = resolveWarehouseFilter(warehouses)
        val today = LocalDate.now()
        val fallbackYear = (year ?: today.year).coerceIn(2000, today.year)

        val metaMap = mapper.selectMsnMetaRows(codes).associateBy { it.msn }
        val shelfMap = loadShelfDates(codes)
        val seriesMap = mapper.selectMsnDailySeries(filter.rules, filter.warehouses, codes)
            .filter { it.statDate != null }
            .groupBy { it.msn }

        val items = codes.map { msn ->
            val meta = metaMap[msn]
            val daily = seriesMap[msn].orEmpty().sortedBy { it.statDate }
            val shelfDate = shelfMap[msn]
            val firstDate = shelfDate ?: daily.firstOrNull()?.statDate
            val targetYear = (years?.get(msn) ?: fallbackYear).coerceIn(2000, today.year)
            CompassMsnCompareItem(
                msn = msn,
                osn = meta?.osn,
                productName = meta?.productName,
                imageUrl = meta?.imageUrl,
                productUrl = meta?.productUrl,
                categoryName = meta?.categoryName,
                warehouse = warehouseOf(msn, filter.rules),
                firstShelfDate = firstDate,
                firstShelfFromExport = shelfDate != null,
                year = targetYear,
                segments = listOf(
                    buildCompareSegment(CompassMsnCompareSegmentType.FIRST_14, firstDate, daily, today),
                    buildCompareSegment(
                        CompassMsnCompareSegmentType.PEAK_14,
                        peakWindowStart(daily),
                        daily,
                        today
                    ),
                    buildCompareSegment(
                        CompassMsnCompareSegmentType.YEAR_14,
                        yearWindowStart(daily, targetYear, today),
                        daily,
                        today
                    )
                )
            )
        }

        return CompassMsnCompareResponse(year = fallbackYear, items = items)
    }

    /** 货号首次上架日期：compass_msn_shelf 里的罗盘导出「首次上架时间」 */
    private fun loadShelfDates(msns: List<String>): Map<String, LocalDate> =
        msns.chunked(500)
            .flatMap { msnShelfMapper.selectByMsns(it) }
            .associate { it.msn to it.firstShelfTime.toLocalDate() }

    /** 峰值销售 14 天：以有数据的日期为窗口起点，取销售额最高的连续 14 天 */
    private fun peakWindowStart(daily: List<CompassMsnDailyRow>): LocalDate? {
        var bestStart: LocalDate? = null
        var bestAmount: BigDecimal? = null
        daily.forEach { candidate ->
            val start = candidate.statDate ?: return@forEach
            val end = start.plusDays(SEGMENT_DAYS - 1L)
            var amount = BigDecimal.ZERO
            daily.forEach { row ->
                val date = row.statDate
                if (date != null && !date.isBefore(start) && !date.isAfter(end)) {
                    amount = amount.add(row.salesAmount)
                }
            }
            if (bestAmount == null || amount > bestAmount) {
                bestAmount = amount
                bestStart = start
            }
        }
        return bestStart
    }

    /** 所选年份内最近 14 天：以该年最后一个有数据的日期为终点，不跨年 */
    private fun yearWindowStart(daily: List<CompassMsnDailyRow>, year: Int, today: LocalDate): LocalDate? {
        val yearStart = LocalDate.of(year, 1, 1)
        val yearEnd = LocalDate.of(year, 12, 31).let { if (it.isAfter(today)) today else it }
        if (yearStart.isAfter(yearEnd)) return null
        val last = daily.lastOrNull { row ->
            val date = row.statDate
            date != null && !date.isBefore(yearStart) && !date.isAfter(yearEnd)
        }?.statDate ?: return null
        val start = last.minusDays(SEGMENT_DAYS - 1L)
        return if (start.isBefore(yearStart)) yearStart else start
    }

    private fun buildCompareSegment(
        type: CompassMsnCompareSegmentType,
        start: LocalDate?,
        daily: List<CompassMsnDailyRow>,
        today: LocalDate
    ): CompassMsnCompareSegment {
        if (start == null || start.isAfter(today)) {
            return CompassMsnCompareSegment(type = type.value)
        }
        val end = start.plusDays(SEGMENT_DAYS - 1L).let { if (it.isAfter(today)) today else it }
        var qty = 0L
        var amount = BigDecimal.ZERO
        var exposure = 0L
        var detail = 0L
        var cart = 0L
        var activeDays = 0
        daily.forEach { row ->
            val date = row.statDate
            if (date != null && !date.isBefore(start) && !date.isAfter(end)) {
                qty += row.salesQty
                amount = amount.add(row.salesAmount)
                exposure += row.exposureUv
                detail += row.detailUv
                cart += row.cartUv
                if (row.salesQty > 0) activeDays++
            }
        }
        return CompassMsnCompareSegment(
            type = type.value,
            startDate = start,
            endDate = end,
            days = (ChronoUnit.DAYS.between(start, end) + 1).toInt(),
            metrics = CompassMsnCompareMetrics(
                salesQty = qty,
                salesAmount = amount,
                avgPrice = ratio(amount, BigDecimal.valueOf(qty)),
                exposureUv = exposure,
                detailUv = detail,
                cartUv = cart,
                clickRate = percent(detail, exposure),
                cartRate = percent(cart, detail),
                conversionRate = percent(qty, detail),
                activeDays = activeDays
            ),
            trend = buildCompareTrend(start, end, daily)
        )
    }

    /** 分段内逐日趋势：无统计记录的日期补 0，保证曲线横轴连续 */
    private fun buildCompareTrend(
        start: LocalDate,
        end: LocalDate,
        daily: List<CompassMsnDailyRow>
    ): List<CompassMsnCompareTrendPoint> {
        val byDate = daily.mapNotNull { row -> row.statDate?.let { it to row } }.toMap()
        val points = mutableListOf<CompassMsnCompareTrendPoint>()
        var date = start
        while (!date.isAfter(end)) {
            val row = byDate[date]
            val qty = row?.salesQty ?: 0L
            val amount = row?.salesAmount ?: BigDecimal.ZERO
            val exposure = row?.exposureUv ?: 0L
            val detail = row?.detailUv ?: 0L
            val cart = row?.cartUv ?: 0L
            points += CompassMsnCompareTrendPoint(
                statDate = date,
                salesQty = qty,
                salesAmount = amount,
                avgPrice = if (qty > 0) ratio(amount, BigDecimal.valueOf(qty)) else null,
                exposureUv = exposure,
                detailUv = detail,
                cartUv = cart,
                clickRate = if (exposure > 0) percent(detail, exposure) else null,
                cartRate = if (detail > 0) percent(cart, detail) else null,
                conversionRate = if (detail > 0) percent(qty, detail) else null,
                sold = qty > 0
            )
            date = date.plusDays(1)
        }
        return points
    }

    private data class OsnProductGroup(        val key: String,
        val osn: String?,
        var msn: String = "",
        var productName: String? = null,
        var imageUrl: String? = null,
        var productUrl: String? = null,
        var categoryName: String? = null,
        var warehouse: String = UNCONFIGURED_WAREHOUSE,
        var salesQty: Long = 0,
        var salesAmount: BigDecimal = BigDecimal.ZERO,
        var exposureUv: Long = 0,
        var detailUv: Long = 0,
        var favoriteCount: Long = 0,
        var cartUv: Long = 0,
        var customerCount: Long = 0,
        var msnCount: Int = 0,
        var matched: Boolean = false,
        var matchedList: Boolean = false,
        var repAmount: BigDecimal = BigDecimal.valueOf(-1)
    )

    private fun normalizeList(values: List<String>?): List<String>? =
        values.orEmpty()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .takeIf { it.isNotEmpty() }

    /** 款号粒度：货号聚合结果按款号合并后排序分页，动销天数仅回查当前页。 */
    private fun buildOsnProducts(
        range: AnalysisRange,
        filter: WarehouseFilter,
        categories: List<String>?,
        keyword: String?,
        msns: List<String>?,
        osns: List<String>?,
        sort: String,
        order: String,
        page: Long,
        size: Long
    ): Pair<Long, List<CompassProductAnalysisItem>> {
        val groups = LinkedHashMap<String, OsnProductGroup>()
        val listFilterActive = msns != null || osns != null
        mapper.selectOsnSourceRows(
            range.start, range.end, range.useDateIndex, filter.rules, filter.warehouses, categories
        ).forEach { row ->
            val osn = row.osn?.trim()?.takeIf { it.isNotEmpty() }
            val key = osn ?: row.msn
            val group = groups.getOrPut(key) { OsnProductGroup(key, osn) }
            group.salesQty += row.salesQty
            group.salesAmount += row.salesAmount
            group.exposureUv += row.exposureUv
            group.detailUv += row.detailUv
            group.favoriteCount += row.favoriteCount
            group.cartUv += row.cartUv
            group.customerCount += row.customerCount
            group.msnCount += 1
            if (keyword != null && !group.matched) {
                group.matched = key.contains(keyword, ignoreCase = true) ||
                    row.msn.contains(keyword, ignoreCase = true) ||
                    row.productName?.contains(keyword, ignoreCase = true) == true
            }
            if (listFilterActive && !group.matchedList) {
                group.matchedList = msns?.contains(row.msn) == true ||
                    osns?.contains(osn ?: "") == true
            }
            if (row.salesAmount > group.repAmount) {
                group.repAmount = row.salesAmount
                group.msn = row.msn
                group.productName = row.productName
                group.imageUrl = row.imageUrl
                group.productUrl = row.productUrl
                group.categoryName = row.categoryName
                group.warehouse = warehouseOf(row.msn, filter.rules)
            } else {
                if (group.productName.isNullOrBlank()) group.productName = row.productName
                if (group.imageUrl.isNullOrBlank()) group.imageUrl = row.imageUrl
                if (group.productUrl.isNullOrBlank()) group.productUrl = row.productUrl
                if (group.categoryName.isNullOrBlank()) group.categoryName = row.categoryName
            }
        }

        val items = groups.values
            .asSequence()
            .filter { (keyword == null || it.matched) && (!listFilterActive || it.matchedList) }
            .map { group ->
                CompassProductAnalysisItem(
                    msn = group.msn,
                    osn = group.osn,
                    productName = group.productName?.takeIf { it.isNotBlank() },
                    imageUrl = group.imageUrl?.takeIf { it.isNotBlank() },
                    productUrl = normalizeProductUrl(group.productUrl),
                    categoryName = normalizeCategory(group.categoryName),
                    warehouse = group.warehouse,
                    msnCount = group.msnCount,
                    salesQty = group.salesQty,
                    salesAmount = group.salesAmount,
                    avgPrice = ratio(group.salesAmount, BigDecimal.valueOf(group.salesQty)),
                    exposureUv = group.exposureUv,
                    detailUv = group.detailUv,
                    favoriteCount = group.favoriteCount,
                    cartUv = group.cartUv,
                    clickRate = percent(group.detailUv, group.exposureUv),
                    conversionRate = percent(group.salesQty, group.detailUv),
                    cartRate = percent(group.cartUv, group.detailUv),
                    exposureUvValue = ratio(group.salesAmount, group.exposureUv.toBigDecimal()),
                    detailUvValue = ratio(group.salesAmount, group.detailUv.toBigDecimal()),
                    customerCount = group.customerCount,
                    customerPrice = ratio(group.salesAmount, BigDecimal.valueOf(group.customerCount)),
                    activeDays = 0
                )
            }
            .toList()

        val total = items.size.toLong()
        val sorted = sortProductItems(items, sort, order)
        val offset = ((page - 1) * size).coerceAtMost(total)
        val pageItems = sorted.subList(offset.toInt(), (offset + size).coerceAtMost(total).toInt())
        if (pageItems.isEmpty()) return total to emptyList()

        val keys = pageItems.map { it.osn ?: it.msn }.distinct()
        val activeDays = mapper.selectOsnActiveDays(
            range.start, range.end, filter.rules, filter.warehouses, categories, keys
        ).associate { it.grp to it.activeDays }
        return total to pageItems.map {
            it.copy(activeDays = activeDays[it.osn ?: it.msn] ?: 0)
        }
    }

    private fun sortProductItems(
        items: List<CompassProductAnalysisItem>,
        sort: String,
        order: String
    ): List<CompassProductAnalysisItem> {
        val comparator: Comparator<CompassProductAnalysisItem> = when (sort) {
            "salesQty" -> compareBy { it.salesQty }
            "avgPrice" -> compareBy { it.avgPrice }
            "exposureUv" -> compareBy { it.exposureUv }
            "detailUv" -> compareBy { it.detailUv }
            "favoriteCount" -> compareBy { it.favoriteCount }
            "cartUv" -> compareBy { it.cartUv }
            "clickRate" -> compareBy { it.clickRate }
            "conversionRate" -> compareBy { it.conversionRate }
            "cartRate" -> compareBy { it.cartRate }
            "exposureUvValue" -> compareBy { it.exposureUvValue }
            "detailUvValue" -> compareBy { it.detailUvValue }
            "customerCount" -> compareBy { it.customerCount }
            else -> compareBy { it.salesAmount }
        }
        val primary = if (order == "asc") comparator else comparator.reversed()
        return items.sortedWith(
            primary.thenByDescending { it.salesAmount }.thenBy { it.osn ?: it.msn }
        )
    }

    private fun warehouseOf(msn: String, rules: List<WarehousePrefixRule>): String =
        rules.firstOrNull { msn.startsWith(it.prefix) }?.groupName ?: UNCONFIGURED_WAREHOUSE

    private fun toProductItem(
        msn: String,
        osn: String?,
        productName: String?,
        imageUrl: String?,
        productUrl: String?,
        categoryName: String?,
        warehouse: String,
        salesQty: Long,
        salesAmount: BigDecimal,
        exposureUv: Long,
        detailUv: Long,
        favoriteCount: Long,
        cartUv: Long,
        customerCount: Long,
        activeDays: Int
    ): CompassProductAnalysisItem = CompassProductAnalysisItem(
        msn = msn,
        osn = osn?.takeIf { it.isNotBlank() },
        productName = productName?.takeIf { it.isNotBlank() },
        imageUrl = imageUrl?.takeIf { it.isNotBlank() },
        productUrl = normalizeProductUrl(productUrl),
        categoryName = normalizeCategory(categoryName),
        warehouse = warehouse,
        salesQty = salesQty,
        salesAmount = salesAmount,
        avgPrice = ratio(salesAmount, BigDecimal.valueOf(salesQty)),
        exposureUv = exposureUv,
        detailUv = detailUv,
        favoriteCount = favoriteCount,
        cartUv = cartUv,
        clickRate = percent(detailUv, exposureUv),
        conversionRate = percent(salesQty, detailUv),
        cartRate = percent(cartUv, detailUv),
        exposureUvValue = ratio(salesAmount, exposureUv.toBigDecimal()),
        detailUvValue = ratio(salesAmount, detailUv.toBigDecimal()),
        customerCount = customerCount,
        customerPrice = ratio(salesAmount, BigDecimal.valueOf(customerCount)),
        activeDays = activeDays
    )

    private fun buildCategoryItems(
        rows: List<CompassAnalysisCategoryRow>,
        prevRows: List<CompassAnalysisCategoryRow>,
        onlineByName: Map<String, Int> = emptyMap()
    ): List<CompassCategoryAnalysisItem> {
        val totalQty = rows.sumOf { it.salesQty }
        val totalAmount = rows.fold(BigDecimal.ZERO) { acc, row -> acc + row.salesAmount }
        val prevMap = prevRows.filter { it.totalRow == 0 }.associateBy { it.name }

        return rows.filter { it.totalRow == 0 }.map { row ->
            val metrics = toMetrics(row).withOnline(onlineByName[row.name] ?: 0)
            val prev = prevMap[row.name]?.let { toMetrics(it) } ?: CompassAnalysisMetrics()
            CompassCategoryAnalysisItem(
                name = row.name,
                metrics = metrics,
                salesQtyShare = share(metrics.salesQty.toBigDecimal(), totalQty.toBigDecimal()),
                salesAmountShare = share(metrics.salesAmount, totalAmount),
                changes = buildChanges(metrics, prev)
            )
        }.sortedByDescending { it.metrics.salesAmount }
    }

    private fun buildPriceBands(rows: List<CompassAnalysisPriceBandRow>): List<CompassPriceBandAnalysisItem> {
        val valid = rows.filter { it.salesQty > 0 || it.salesAmount > BigDecimal.ZERO }
        val arranged = PRICE_BAND_ORDER.mapNotNull { name -> valid.firstOrNull { it.name == name } }
        val totalQty = arranged.sumOf { it.salesQty }
        val totalAmount = arranged.fold(BigDecimal.ZERO) { acc, row -> acc + row.salesAmount }
        return arranged.map { row ->
            CompassPriceBandAnalysisItem(
                name = row.name,
                salesQty = row.salesQty,
                salesAmount = row.salesAmount,
                avgPrice = ratio(row.salesAmount, row.salesQty.toBigDecimal()),
                salesQtyShare = share(row.salesQty.toBigDecimal(), totalQty.toBigDecimal()),
                salesAmountShare = share(row.salesAmount, totalAmount)
            )
        }
    }

    private fun buildNewProductSummary(
        rows: List<CompassNewProductRow>,
        totalSalesAmount: BigDecimal
    ): CompassNewProductSummary {
        val activeRows = rows.filter { it.salesQty > 0 }
        val styles = rows.mapNotNull { styleKey(it) }.toSet()
        val activeStyles = activeRows.mapNotNull { styleKey(it) }.toSet()
        val salesQty = rows.sumOf { it.salesQty }
        val salesAmount = rows.fold(BigDecimal.ZERO) { acc, row -> acc + row.salesAmount }
        val exposureUv = rows.sumOf { it.exposureUv }
        val detailUv = rows.sumOf { it.detailUv }

        return CompassNewProductSummary(
            newMsns = rows.size,
            activeMsns = activeRows.size,
            msnActiveRate = percent(activeRows.size.toLong(), rows.size.toLong()),
            newStyles = styles.size,
            activeStyles = activeStyles.size,
            styleActiveRate = percent(activeStyles.size.toLong(), styles.size.toLong()),
            salesQty = salesQty,
            salesAmount = salesAmount,
            avgPrice = ratio(salesAmount, salesQty.toBigDecimal()),
            exposureUv = exposureUv,
            detailUv = detailUv,
            clickRate = percent(detailUv, exposureUv),
            conversionRate = percent(salesQty, detailUv),
            totalSalesAmount = totalSalesAmount,
            salesAmountShare = share(salesAmount, totalSalesAmount)
        )
    }

    private fun buildNewProductTrend(rows: List<CompassNewProductRow>): List<CompassNewProductTrendPoint> {
        return rows.filter { it.firstDate != null }
            .groupBy { it.firstDate!! }
            .toSortedMap()
            .map { (date, list) ->
                val active = list.filter { it.salesQty > 0 }
                CompassNewProductTrendPoint(
                    statDate = date,
                    newMsns = list.size,
                    activeMsns = active.size,
                    activeRate = percent(active.size.toLong(), list.size.toLong()),
                    salesQty = list.sumOf { it.salesQty },
                    salesAmount = list.fold(BigDecimal.ZERO) { acc, row -> acc + row.salesAmount }
                )
            }
    }

    private fun buildNewProductCategories(rows: List<CompassNewProductRow>): List<CompassNewProductCategoryItem> {
        val totalAmount = rows.fold(BigDecimal.ZERO) { acc, row -> acc + row.salesAmount }
        return rows.groupBy { normalizeCategory(it.categoryName) }
            .map { (name, list) ->
                val active = list.filter { it.salesQty > 0 }
                val styles = list.mapNotNull { styleKey(it) }.toSet()
                val activeStyles = active.mapNotNull { styleKey(it) }.toSet()
                val salesQty = list.sumOf { it.salesQty }
                val salesAmount = list.fold(BigDecimal.ZERO) { acc, row -> acc + row.salesAmount }
                CompassNewProductCategoryItem(
                    name = name,
                    newMsns = list.size,
                    activeMsns = active.size,
                    activeRate = percent(active.size.toLong(), list.size.toLong()),
                    newStyles = styles.size,
                    activeStyles = activeStyles.size,
                    salesQty = salesQty,
                    salesAmount = salesAmount,
                    avgPrice = ratio(salesAmount, salesQty.toBigDecimal()),
                    salesAmountShare = share(salesAmount, totalAmount)
                )
            }
            .sortedByDescending { it.salesAmount }
    }

    private fun buildNewProductItems(rows: List<CompassNewProductRow>): List<CompassNewProductItem> {
        return rows.asSequence()
            .sortedWith(
                compareByDescending<CompassNewProductRow> { it.salesAmount }
                    .thenByDescending { it.firstDate }
            )
            .take(NEW_PRODUCT_LIMIT)
            .map { row ->
                CompassNewProductItem(
                    msn = row.msn,
                    osn = row.osn?.takeIf { it.isNotBlank() },
                    productName = row.productName?.takeIf { it.isNotBlank() },
                    imageUrl = row.imageUrl?.takeIf { it.isNotBlank() },
                    categoryName = normalizeCategory(row.categoryName),
                    firstDate = row.firstDate,
                    salesQty = row.salesQty,
                    salesAmount = row.salesAmount,
                    exposureUv = row.exposureUv,
                    detailUv = row.detailUv,
                    clickRate = percent(row.detailUv, row.exposureUv),
                    active = row.salesQty > 0
                )
            }
            .toList()
    }

    /**
     * 汇总表就绪时走预聚合；首次部署构建完成前回退百万级明细查询。
     */
    private fun queryTotals(
        startDate: LocalDate,
        endDate: LocalDate,
        useDateIndex: Boolean,
        filter: WarehouseFilter
    ): CompassAnalysisTotalsRow {
        if (!summaryService.isReady()) {
            return mapper.selectTotals(
                startDate, endDate, useDateIndex, filter.rules, filter.warehouses
            )
        }
        val row = summaryMapper.selectTotals(startDate, endDate, filter.warehouses)
        val active = summaryMapper.selectActiveCounts(startDate, endDate, filter.warehouses)
        row.activeMsns = active.activeMsns
        row.activeStyles = active.activeStyles
        return row
    }

    private fun querySalesAmount(
        startDate: LocalDate,
        endDate: LocalDate,
        useDateIndex: Boolean,
        filter: WarehouseFilter
    ): BigDecimal {
        if (!summaryService.isReady()) {
            return mapper.selectTotals(
                startDate, endDate, useDateIndex, filter.rules, filter.warehouses
            ).salesAmount
        }
        return summaryMapper.selectSalesAmount(startDate, endDate, filter.warehouses)
            ?: BigDecimal.ZERO
    }

    private fun queryDailyRows(
        startDate: LocalDate,
        endDate: LocalDate,
        useDateIndex: Boolean,
        filter: WarehouseFilter
    ): List<CompassAnalysisDailyRow> =
        if (summaryService.isReady()) {
            summaryMapper.selectDailyRows(startDate, endDate, filter.warehouses)
        } else {
            mapper.selectDailyRows(
                startDate, endDate, useDateIndex, filter.rules, filter.warehouses
            )
        }

    /** 开头为月头或结尾为月尾，且跨月数超过 3 时，趋势按月聚合 */
    private fun isMonthlyTrend(startDate: LocalDate, endDate: LocalDate): Boolean {
        val aligned = startDate.dayOfMonth == 1 || endDate.dayOfMonth == endDate.lengthOfMonth()
        if (!aligned) return false
        val months = ChronoUnit.MONTHS.between(YearMonth.from(startDate), YearMonth.from(endDate)) + 1
        return months > 3
    }

    private fun buildMonthlyTrend(rows: List<CompassAnalysisDailyRow>): List<CompassAnalysisTrendPoint> =
        rows.mapNotNull { row -> row.statDate?.let { YearMonth.from(it) to row } }
            .groupBy({ it.first }, { it.second })
            .toSortedMap()
            .map { (month, monthRows) ->
                val salesQty = monthRows.sumOf { it.salesQty }
                val salesAmount = monthRows.fold(BigDecimal.ZERO) { acc, row -> acc + row.salesAmount }
                val exposureUv = monthRows.sumOf { it.exposureUv }
                val detailUv = monthRows.sumOf { it.detailUv }
                CompassAnalysisTrendPoint(
                    statDate = month.atDay(1),
                    salesQty = salesQty,
                    salesAmount = salesAmount,
                    exposureUv = exposureUv,
                    detailUv = detailUv,
                    customerCount = monthRows.sumOf { it.customerCount },
                    clickRate = percent(detailUv, exposureUv)
                )
            }

    private fun queryCategoryDailyTotals(
        startDate: LocalDate,
        endDate: LocalDate,
        useDateIndex: Boolean,
        filter: WarehouseFilter
    ): List<CompassCategoryDailyTotal> {
        if (!summaryService.isReady()) {
            return mapper.selectCategoryDailyTotals(
                startDate, endDate, useDateIndex, filter.rules, filter.warehouses
            )
        }
        return summaryMapper.selectCategoryDailyTotals(
            startDate, endDate, filter.warehouses
        )
    }

    private fun queryCategoryDailyRows(
        startDate: LocalDate,
        endDate: LocalDate,
        useDateIndex: Boolean,
        filter: WarehouseFilter,
        categoryName: String
    ): List<CompassCategoryTrendRow> {
        if (!summaryService.isReady()) {
            return mapper.selectCategoryDailyRows(
                startDate, endDate, useDateIndex, filter.rules, filter.warehouses, categoryName
            )
        }
        return summaryMapper.selectCategoryDailyRows(
            startDate, endDate, filter.warehouses, categoryName
        )
    }

    /** 供应商汇总：货号级日汇总就绪时走预聚合表，否则回退明细聚合 */
    private fun querySupplierRows(
        startDate: LocalDate,
        endDate: LocalDate,
        useDateIndex: Boolean,
        filter: WarehouseFilter
    ): List<CompassAnalysisCategoryRow> {
        if (!summaryService.isMsnDailyReady()) {
            return mapper.selectSupplierRows(
                startDate, endDate, useDateIndex, filter.rules, filter.warehouses
            )
        }
        val version = summaryService.dataVersion()
        val key = "$startDate|$endDate|${filter.warehouses.sorted().joinToString(",")}"
        val now = System.currentTimeMillis()
        supplierRowsCache[key]
            ?.takeIf { it.version == version && now - it.cachedAt < SUPPLIER_ROWS_TTL_MS }
            ?.let { return it.rows }
        val rows = summaryMapper.selectSupplierDailyRows(startDate, endDate, filter.warehouses)
        if (supplierRowsCache.size > 200) supplierRowsCache.clear()
        supplierRowsCache[key] = SupplierRowsCacheEntry(version, now, rows)
        return rows
    }

    private fun queryCategoryRows(
        startDate: LocalDate,
        endDate: LocalDate,
        useDateIndex: Boolean,
        filter: WarehouseFilter
    ): List<CompassAnalysisCategoryRow> {
        if (!summaryService.isReady()) {
            return mapper.selectCategoryRows(
                startDate, endDate, useDateIndex, filter.rules, filter.warehouses
            )
        }
        val rows = summaryMapper.selectCategoryRows(startDate, endDate, filter.warehouses)
        if (rows.isEmpty()) return rows
        val active = summaryMapper
            .selectActiveCategoryRows(startDate, endDate, filter.warehouses)
            .associateBy { it.name }
        rows.forEach { row ->
            active[row.name]?.let {
                row.activeMsns = it.activeMsns
                row.activeStyles = it.activeStyles
            }
        }
        return rows
    }

    /** 区间内各三级分类的在架货号去重数 + 合计行（不受汇总表就绪状态影响，始终走明细） */
    private fun queryCategoryOnlineRows(
        startDate: LocalDate,
        endDate: LocalDate,
        useDateIndex: Boolean,
        filter: WarehouseFilter
    ): List<CompassAnalysisCategoryOnlineRow> =
        mapper.selectCategoryOnlineRows(
            startDate, endDate, useDateIndex, filter.rules, filter.warehouses
        )

    private fun queryPriceBandRows(
        startDate: LocalDate,
        endDate: LocalDate,
        useDateIndex: Boolean,
        filter: WarehouseFilter
    ): List<CompassAnalysisPriceBandRow> =
        if (summaryService.isReady()) {
            summaryMapper.selectPriceBandRows(startDate, endDate, filter.warehouses)
        } else {
            mapper.selectPriceBandRows(
                startDate, endDate, useDateIndex, filter.rules, filter.warehouses
            )
        }

    private fun queryNewProductRows(
        windows: ProductWindows,
        filter: WarehouseFilter
    ): List<CompassNewProductRow> =
        if (summaryService.isReady()) {
            summaryMapper.selectNewProductCohortRows(
                windows.cohortStart, windows.cohortEnd,
                windows.activityStart, windows.activityEnd,
                filter.warehouses
            )
        } else {
            mapper.selectNewProductCohortRows(
                windows.cohortStart, windows.cohortEnd,
                windows.activityStart, windows.activityEnd,
                filter.rules, filter.warehouses
            )
        }

    private fun toMetrics(row: CompassAnalysisTotalsRow): CompassAnalysisMetrics = metricsOf(
        salesQty = row.salesQty,
        salesAmount = row.salesAmount,
        exposureUv = row.exposureUv,
        detailUv = row.detailUv,
        favoriteCount = row.favoriteCount,
        cartUv = row.cartUv,
        customerCount = row.customerCount,
        brandNewCustomerCount = row.brandNewCustomerCount,
        activeStyles = row.activeStyles,
        activeMsns = row.activeMsns
    )

    private fun toMetrics(row: CompassAnalysisCategoryRow): CompassAnalysisMetrics = metricsOf(
        salesQty = row.salesQty,
        salesAmount = row.salesAmount,
        exposureUv = row.exposureUv,
        detailUv = row.detailUv,
        favoriteCount = row.favoriteCount,
        cartUv = row.cartUv,
        customerCount = row.customerCount,
        brandNewCustomerCount = 0,
        activeStyles = row.activeStyles,
        activeMsns = row.activeMsns
    )

    /** 补全在线货号与动销率（动销率 = 动销货号 / 在线货号） */
    private fun CompassAnalysisMetrics.withOnline(onlineMsns: Int): CompassAnalysisMetrics =
        copy(
            onlineMsns = onlineMsns,
            sellThroughRate = percent(activeMsns.toLong(), onlineMsns.toLong())
        )

    private fun metricsOf(
        salesQty: Long,
        salesAmount: BigDecimal,
        exposureUv: Long,
        detailUv: Long,
        favoriteCount: Long,
        cartUv: Long,
        customerCount: Long,
        brandNewCustomerCount: Long,
        activeStyles: Int,
        activeMsns: Int
    ): CompassAnalysisMetrics = CompassAnalysisMetrics(
        salesQty = salesQty,
        salesAmount = salesAmount,
        avgPrice = ratio(salesAmount, salesQty.toBigDecimal()),
        exposureUv = exposureUv,
        detailUv = detailUv,
        favoriteCount = favoriteCount,
        cartUv = cartUv,
        customerCount = customerCount,
        brandNewCustomerCount = brandNewCustomerCount,
        activeStyles = activeStyles,
        activeMsns = activeMsns,
        clickRate = percent(detailUv, exposureUv),
        conversionRate = percent(salesQty, detailUv),
        uvValue = ratio(salesAmount, exposureUv.toBigDecimal()),
        customerPrice = ratio(salesAmount, customerCount.toBigDecimal())
    )

    private fun buildChanges(
        current: CompassAnalysisMetrics,
        previous: CompassAnalysisMetrics
    ): CompassAnalysisChanges = CompassAnalysisChanges(
        salesQty = change(current.salesQty.toBigDecimal(), previous.salesQty.toBigDecimal()),
        salesAmount = change(current.salesAmount, previous.salesAmount),
        avgPrice = change(current.avgPrice, previous.avgPrice),
        exposureUv = change(current.exposureUv.toBigDecimal(), previous.exposureUv.toBigDecimal()),
        detailUv = change(current.detailUv.toBigDecimal(), previous.detailUv.toBigDecimal()),
        customerCount = change(current.customerCount.toBigDecimal(), previous.customerCount.toBigDecimal()),
        activeMsns = change(current.activeMsns.toBigDecimal(), previous.activeMsns.toBigDecimal()),
        clickRate = change(current.clickRate, previous.clickRate),
        conversionRate = change(current.conversionRate, previous.conversionRate)
    )

    private fun buildNewProductChanges(
        current: CompassNewProductSummary,
        previous: CompassNewProductSummary
    ): CompassNewProductChanges = CompassNewProductChanges(
        newMsns = change(current.newMsns.toBigDecimal(), previous.newMsns.toBigDecimal()),
        activeMsns = change(current.activeMsns.toBigDecimal(), previous.activeMsns.toBigDecimal()),
        msnActiveRate = change(current.msnActiveRate, previous.msnActiveRate),
        newStyles = change(current.newStyles.toBigDecimal(), previous.newStyles.toBigDecimal()),
        activeStyles = change(current.activeStyles.toBigDecimal(), previous.activeStyles.toBigDecimal()),
        styleActiveRate = change(current.styleActiveRate, previous.styleActiveRate),
        salesQty = change(current.salesQty.toBigDecimal(), previous.salesQty.toBigDecimal()),
        salesAmount = change(current.salesAmount, previous.salesAmount),
        avgPrice = change(current.avgPrice, previous.avgPrice),
        salesAmountShare = change(current.salesAmountShare, previous.salesAmountShare),
        clickRate = change(current.clickRate, previous.clickRate),
        conversionRate = change(current.conversionRate, previous.conversionRate)
    )

    private data class AnalysisRange(
        val days: Int,
        val start: LocalDate,
        val end: LocalDate
    ) {
        val useDateIndex: Boolean get() = days <= DATE_INDEX_MAX_DAYS
    }

    /** 新品批次窗口：cohort 决定「哪些货号算新品」，activity 决定统计动销的日期区间。 */
    private data class ProductWindows(
        val cohortStart: LocalDate,
        val cohortEnd: LocalDate,
        val activityStart: LocalDate,
        val activityEnd: LocalDate,
        val launchMonth: YearMonth?
    ) {
        val days: Int get() = (ChronoUnit.DAYS.between(activityStart, activityEnd) + 1).toInt()
        val useDateIndex: Boolean get() = days <= DATE_INDEX_MAX_DAYS
    }

    private fun normalizeCompare(compare: String?): String {
        val value = compare?.trim()
        return when (value) {
            COMPARE_LAST_MONTH, COMPARE_LAST_YEAR, COMPARE_NONE -> value
            else -> COMPARE_PREV
        }
    }

    private fun normalizeProductMode(mode: String?): String {
        val value = mode?.trim()
        return when (value) {
            MODE_LAUNCH, MODE_NEXT -> value
            else -> MODE_RANGE
        }
    }

    /** 对比窗口：前一周期取紧邻的等长区间；上月/去年同期按端点平移；不对比返回 null。 */
    private fun comparisonDates(
        start: LocalDate,
        end: LocalDate,
        compareMode: String
    ): Pair<LocalDate, LocalDate>? = when (compareMode) {
        COMPARE_NONE -> null
        COMPARE_LAST_MONTH -> start.minusMonths(1) to end.minusMonths(1)
        COMPARE_LAST_YEAR -> start.minusYears(1) to end.minusYears(1)
        else -> {
            val prevEnd = start.minusDays(1)
            prevEnd.minusDays(ChronoUnit.DAYS.between(start, end)) to prevEnd
        }
    }

    private fun resolveProductWindows(
        mode: String,
        launchMonth: YearMonth?,
        days: Int?,
        startDate: LocalDate?,
        endDate: LocalDate?
    ): ProductWindows? {
        if (mode == MODE_RANGE) {
            val range = resolveRange(days, startDate, endDate) ?: return null
            return ProductWindows(range.start, range.end, range.start, range.end, null)
        }
        val month = launchMonth ?: run {
            val latest = mapper.selectMaxStatDate() ?: LocalDate.now()
            YearMonth.from(latest).minusMonths(1)
        }
        val activityMonth = if (mode == MODE_NEXT) month.plusMonths(1) else month
        return ProductWindows(
            cohortStart = month.atDay(1),
            cohortEnd = month.atEndOfMonth(),
            activityStart = activityMonth.atDay(1),
            activityEnd = activityMonth.atEndOfMonth(),
            launchMonth = month
        )
    }

    /**
     * 新品对比窗口：按月份模式时为上一个上新批次（上月批次或去年同月批次），
     * 区间模式时沿用日期区间对比规则。
     */
    private fun productComparisonWindows(
        windows: ProductWindows,
        compareMode: String
    ): ProductWindows? {
        if (compareMode == COMPARE_NONE) return null
        val launchMonth = windows.launchMonth
        if (launchMonth == null) {
            val (prevStart, prevEnd) = comparisonDates(
                windows.activityStart, windows.activityEnd, compareMode
            ) ?: return null
            return ProductWindows(prevStart, prevEnd, prevStart, prevEnd, null)
        }
        val prevLaunchMonth = if (compareMode == COMPARE_LAST_YEAR) {
            launchMonth.minusYears(1)
        } else {
            launchMonth.minusMonths(1)
        }
        val offsetMonths = ChronoUnit.MONTHS.between(
            YearMonth.from(windows.cohortStart),
            YearMonth.from(windows.activityStart)
        )
        val prevActivityMonth = prevLaunchMonth.plusMonths(offsetMonths)
        return ProductWindows(
            cohortStart = prevLaunchMonth.atDay(1),
            cohortEnd = prevLaunchMonth.atEndOfMonth(),
            activityStart = prevActivityMonth.atDay(1),
            activityEnd = prevActivityMonth.atEndOfMonth(),
            launchMonth = prevLaunchMonth
        )
    }

    /**
     * 时间轴默认区间结束到今天：数据尚未更新的后续日期保留列并显示「-」，
     * 而不是把日期轴截断在最后一次导入的日期。
     */
    private fun timelineRange(
        days: Int?,
        startDate: LocalDate?,
        endDate: LocalDate?
    ): AnalysisRange? {
        if (startDate != null || endDate != null) return resolveRange(days, startDate, endDate)
        val latest = mapper.selectMaxStatDate() ?: return null
        val today = LocalDate.now()
        val end = if (today.isAfter(latest)) today else latest
        val span = clampDays(days)
        return AnalysisRange(span, end.minusDays((span - 1).toLong()), end)
    }

    private fun resolveRange(days: Int?, startDate: LocalDate?, endDate: LocalDate?): AnalysisRange? {
        if (startDate != null || endDate != null) {
            val start = startDate ?: throw IllegalArgumentException("自定义区间需同时提供开始日期和结束日期")
            val end = endDate ?: throw IllegalArgumentException("自定义区间需同时提供开始日期和结束日期")
            require(!start.isAfter(end)) { "开始日期不能晚于结束日期" }
            val span = (ChronoUnit.DAYS.between(start, end) + 1).toInt()
            require(span <= MAX_RANGE_DAYS) { "日期区间不能超过 $MAX_RANGE_DAYS 天" }
            return AnalysisRange(span, start, end)
        }
        val latest = mapper.selectMaxStatDate() ?: return null
        val span = clampDays(days)
        return AnalysisRange(span, latest.minusDays((span - 1).toLong()), latest)
    }

    private fun clampDays(days: Int?): Int = (days ?: DEFAULT_DAYS).coerceIn(1, MAX_RANGE_DAYS)

    /** 单品分析三级类目选项（全量 distinct，空值归入未分类）。 */
    fun productCategories(): List<String> = mapper.selectProductCategories()

    /** 分仓选项：主仓、主仓（线下款）、华南仓、华东仓等；站外销售已并入主仓。 */
    fun availableWarehouses(): List<String> = (
        warehousePrefixService.listAll()
            .map { it.warehouseName.trim() }
            .filter { it.isNotEmpty() }
            .distinct() + CompassSummaryService.VIP_EXTERNAL_WAREHOUSE
        ).distinct()
        .sortedWith(compareBy({ warehouseOrder(it) }, { it }))

    private fun warehouseOrder(name: String): Int = when {
        name == MAIN_WAREHOUSE -> 0
        name.startsWith(MAIN_WAREHOUSE) -> 1
        else -> 2
    }

    private data class WarehouseFilter(
        val rules: List<WarehousePrefixRule>,
        val warehouses: List<String>
    )

    private fun warehouseConfigs(): List<Pair<String, String>> = warehousePrefixService.listAll()
        .map { it.prefix.trim() to it.warehouseName.trim() }
        .filter { it.first.isNotEmpty() && it.second.isNotEmpty() }
        .distinct()
        .sortedByDescending { it.first.length }

    /**
     * 按 MSN 最长前缀匹配仓库组。未指定（为空）即全部仓库；
     * 兼容「未配置」选项，其余未知仓库名忽略后回退主仓。
     */
    private fun resolveWarehouseFilter(selected: List<String>?): WarehouseFilter {
        val configs = warehouseConfigs()
        val available = configs.map { it.second }.toSet()
        val requested = selected.orEmpty()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val warehouses = when {
            requested.isEmpty() -> emptyList()
            else -> requested
                .filter { it in available || it == UNCONFIGURED_WAREHOUSE }
                .ifEmpty { listOf(MAIN_WAREHOUSE) }
        }
        return WarehouseFilter(
            rules = configs.map { (prefix, name) -> WarehousePrefixRule(prefix, name) },
            warehouses = warehouses
        )
    }

    /** 各仓分析：未指定仓库即全部；未知仓库名忽略。 */
    private fun resolveWarehouseFilterAll(selected: List<String>?): WarehouseFilter {
        val configs = warehouseConfigs()
        val available = configs.map { it.second }.toSet()
        val warehouses = selected.orEmpty()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .filter { it in available || it == UNCONFIGURED_WAREHOUSE }
        return WarehouseFilter(
            rules = configs.map { (prefix, name) -> WarehousePrefixRule(prefix, name) },
            warehouses = warehouses
        )
    }

    private fun priceBandLabel(price: BigDecimal?): String {
        if (price == null || price <= BigDecimal.ZERO) return NO_PRICE_BAND
        return when {
            price < BigDecimal("100") -> "0-99"
            price < BigDecimal("200") -> "100-199"
            price < BigDecimal("300") -> "200-299"
            price < BigDecimal("500") -> "300-499"
            price < BigDecimal("800") -> "500-799"
            price < BigDecimal("1000") -> "800-999"
            else -> "1000+"
        }
    }

    /** 货号维度累加器：用集合去重货号、款号、当月新品与当日动销货号。 */
    private class MsnAccumulator {
        val msns = HashSet<String>()
        val osns = HashSet<String>()
        val newMsns = HashSet<String>()
        val activeMsns = HashSet<String>()

        fun add(msn: String, osn: String, isNew: Boolean, hasSales: Boolean = false) {
            msns.add(msn)
            if (osn.isNotBlank()) osns.add(osn)
            if (isNew) newMsns.add(msn)
            if (hasSales) activeMsns.add(msn)
        }
    }

    private fun normalizeCategory(value: String?): String =
        value?.trim()?.takeIf { it.isNotEmpty() } ?: "未分类"

    /** 商品链接仅放行 http(s)，避免导入数据中的异常协议被前端直接用作 href。 */
    private fun normalizeProductUrl(value: String?): String? =
        value?.trim()?.takeIf {
            it.startsWith("http://", ignoreCase = true) ||
                it.startsWith("https://", ignoreCase = true)
        }

    private fun styleKey(row: CompassNewProductRow): String? =
        row.osn?.trim()?.takeIf { it.isNotEmpty() } ?: row.msn

    private fun percent(numerator: Long, denominator: Long): BigDecimal =
        if (denominator <= 0) {
            BigDecimal.ZERO
        } else {
            BigDecimal.valueOf(numerator).multiply(HUNDRED)
                .divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP)
        }

    private fun share(amount: BigDecimal, total: BigDecimal): BigDecimal =
        if (total <= BigDecimal.ZERO) {
            BigDecimal.ZERO
        } else {
            amount.multiply(HUNDRED).divide(total, 1, RoundingMode.HALF_UP)
        }

    private fun ratio(amount: BigDecimal, divisor: BigDecimal): BigDecimal =
        if (divisor <= BigDecimal.ZERO) {
            BigDecimal.ZERO
        } else {
            amount.divide(divisor, 2, RoundingMode.HALF_UP)
        }

    private fun change(current: BigDecimal, previous: BigDecimal): BigDecimal? {
        if (previous.compareTo(BigDecimal.ZERO) == 0) return null
        return current.subtract(previous).multiply(HUNDRED)
            .divide(previous, 1, RoundingMode.HALF_UP)
    }
}
