package com.soofashion.mpts.module.mcp.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.aikucun.dao.AikucunProductMapper
import com.soofashion.mpts.module.aikucun.dao.AikucunPublishRecordMapper
import com.soofashion.mpts.module.aikucun.entity.AikucunProductEntity
import com.soofashion.mpts.module.aikucun.entity.AikucunPublishRecordEntity
import com.soofashion.mpts.module.aikucun.service.AikucunSalesAnalyticsService
import com.soofashion.mpts.module.compass.dao.CompassAnalysisMapper
import com.soofashion.mpts.module.compass.dao.CompassMsnShelfMapper
import com.soofashion.mpts.module.compass.dto.WarehousePrefixRule
import com.soofashion.mpts.module.compass.service.CompassAnalysisService
import com.soofashion.mpts.module.compass.service.WarehousePrefixConfigService
import com.soofashion.mpts.module.ecommerce.dao.PlatformTimelineMapper
import com.soofashion.mpts.module.inventory.service.StockoutForecastService
import com.soofashion.mpts.module.mcp.dao.McpInsightsMapper
import com.soofashion.mpts.module.mcp.dto.McpCategoryDailyRow
import com.soofashion.mpts.module.mcp.dto.McpMonthlyWarehouseRow
import com.soofashion.mpts.module.mcp.dto.McpMsnSalesRow
import com.soofashion.mpts.module.mcp.dto.McpRejectDailyRow
import com.soofashion.mpts.module.product.dao.ProductMapper
import com.soofashion.mpts.module.product.entity.ProductEntity
import com.soofashion.mpts.module.product.service.ProductService
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * MCP 洞察服务：把「用户自然会怎么问」落到确定的数据口径上。
 *
 * 核心约定：
 * - osn = 款号，msn = 货号；
 * - 主仓/分仓 = 货号前缀最长匹配（warehouse_prefix_config），未匹配归「未配置」；
 * - 新品上架 = compass_msn_shelf.first_shelf_time 落在区间内的货号，按款号聚合；
 * - 唯品会按统计日期 stat_date，爱库存按下单时间 order_create_time；
 * - 金额单位均为元。
 */
@Service
class McpInsightsService(
    private val insightsMapper: McpInsightsMapper,
    private val compassAnalysisMapper: CompassAnalysisMapper,
    private val compassMsnShelfMapper: CompassMsnShelfMapper,
    private val compassAnalysisService: CompassAnalysisService,
    private val warehousePrefixConfigService: WarehousePrefixConfigService,
    private val aikucunSalesAnalyticsService: AikucunSalesAnalyticsService,
    private val aikucunProductMapper: AikucunProductMapper,
    private val aikucunPublishRecordMapper: AikucunPublishRecordMapper,
    private val platformTimelineMapper: PlatformTimelineMapper,
    private val stockoutForecastService: StockoutForecastService,
    private val productService: ProductService,
    private val productMapper: ProductMapper
) {

    // ======================= 数据覆盖 =======================

    fun dataCoverage(): Map<String, Any?> {
        val vip = platformTimelineMapper.selectVipDateRange()
        val tmall = platformTimelineMapper.selectTmallDateRange()
        val pdd = platformTimelineMapper.selectPddDateRange()
        val aikucun = platformTimelineMapper.selectAikucunDateRange()
        val shelf = runCatching { insightsMapper.selectShelfRange() }.getOrNull()
        val productCount = runCatching {
            productMapper.selectCount(QueryWrapper<ProductEntity>().eq("status", 1))
        }.getOrDefault(0L)
        val aikucunProductCount = runCatching {
            aikucunProductMapper.selectCount(QueryWrapper<AikucunProductEntity>())
        }.getOrDefault(0L)

        return linkedMapOf(
            "today" to LocalDate.now().toString(),
            "vipSales" to linkedMapOf(
                "platform" to "唯品会（罗盘）",
                "dateField" to "stat_date 统计日期",
                "earliestDate" to vip.earliest?.toString(),
                "latestDate" to vip.latest?.toString(),
                "description" to "货号粒度销售明细，含销售额/销量/曝光UV/商详UV/客户数/拒退"
            ),
            "vipShelf" to linkedMapOf(
                "platform" to "唯品会首次上架时间",
                "dateField" to "compass_msn_shelf.first_shelf_time",
                "earliestDate" to shelf?.earliest?.toString(),
                "latestDate" to shelf?.latest?.toString(),
                "msnCount" to (shelf?.total ?: 0L),
                "description" to "罗盘导出字段，\u201c最近上架了哪些新品\u201d按此统计"
            ),
            "tmall" to linkedMapOf(
                "platform" to "天猫",
                "dateField" to "stat_date",
                "earliestDate" to tmall.earliest?.toString(),
                "latestDate" to tmall.latest?.toString()
            ),
            "pdd" to linkedMapOf(
                "platform" to "拼多多",
                "dateField" to "stat_date",
                "earliestDate" to pdd.earliest?.toString(),
                "latestDate" to pdd.latest?.toString()
            ),
            "aikucun" to linkedMapOf(
                "platform" to "爱库存",
                "dateField" to "order_create_time 下单时间（左闭右开）",
                "earliestDate" to aikucun.earliest?.toString(),
                "latestDate" to aikucun.latest?.toString(),
                "uploadedProductCount" to aikucunProductCount
            ),
            "localOnShelfProducts" to productCount,
            "notes" to listOf(
                "罗盘数据每日导入，当天可能尚无数据；以 latestDate 为实际数据截止日",
                "唯品会全部历史数据均可查询，支持任意年份/月份/跨年对比",
                "爱库存上传状态以 aikucun_product 平台商品表为准"
            )
        )
    }

    // ======================= 仓库 =======================

    fun warehouses(keyword: String?): Map<String, Any?> {
        val groups = warehousePrefixConfigService.groups(keyword)
        val rules = warehouseRules()
        return linkedMapOf(
            "availableWarehouses" to groups.map { it.warehouseName },
            "groups" to groups.map { group ->
                linkedMapOf(
                    "warehouse" to group.warehouseName,
                    "prefixes" to group.prefixes,
                    "remark" to group.remark,
                    "builtin" to group.builtin
                )
            },
            "matchingRule" to "按货号(msn)前缀最长匹配；归入主仓的款由「主仓」前缀组的配置决定；未匹配任何前缀归入「未配置」",
            "rules" to rules.map { linkedMapOf("prefix" to it.prefix, "warehouse" to it.groupName) }
        )
    }

    // ======================= 类目 =======================

    fun categories(platform: String?, keyword: String?): Map<String, Any?> {
        val normalized = platform?.trim()?.lowercase()
        return if (normalized in setOf("aikucun", "akc", "爱库存")) {
            aikucunCategories(keyword)
        } else {
            vipCategories(keyword)
        }
    }

    private fun vipCategories(keyword: String?): Map<String, Any?> {
        val all = allVipCategories()
        val matched = filterByKeyword(all, keyword).take(MAX_CATEGORY_OUTPUT)
        return linkedMapOf(
            "platform" to "vip",
            "keyword" to keyword,
            "totalCategories" to all.size,
            "matchCount" to matched.size,
            "categories" to matched,
            "note" to "唯品会三级类目取自罗盘销售明细的 category_name；可将其中一个或多个名称传给品类分析/品类趋势工具"
        )
    }

    private fun aikucunCategories(keyword: String?): Map<String, Any?> {
        val rows = insightsMapper.selectAikucunCategoryRows()
        val tokens = keyword?.let { categoryTokens(it) }.orEmpty()
        val matched = rows.filter { row ->
            tokens.isEmpty() || tokens.any { token ->
                (row.categoryName ?: "").contains(token, ignoreCase = true) ||
                    (row.secondCategoryName ?: "").contains(token, ignoreCase = true) ||
                    (row.firstCategoryName ?: "").contains(token, ignoreCase = true)
            }
        }.take(MAX_CATEGORY_OUTPUT)
        return linkedMapOf(
            "platform" to "aikucun",
            "keyword" to keyword,
            "totalCategories" to rows.size,
            "matchCount" to matched.size,
            "categories" to matched.map { row ->
                linkedMapOf(
                    "name" to row.categoryName,
                    "path" to listOfNotNull(
                        row.firstCategoryName?.takeIf { it.isNotBlank() },
                        row.secondCategoryName?.takeIf { it.isNotBlank() },
                        row.categoryName?.takeIf { it.isNotBlank() }
                    ).joinToString(" / "),
                    "productCount" to row.productCount
                )
            },
            "note" to "爱库存类目取自平台商品 aikucun_product 的一/二/三级类目"
        )
    }

    // ======================= 指标口径 =======================

    fun explainMetrics(topic: String?): Map<String, Any?> {
        val items = METRIC_DEFINITIONS
        val key = topic?.trim()?.lowercase()
        val filtered = if (key.isNullOrEmpty()) {
            items
        } else {
            items.filter { it["metric"]!!.lowercase().contains(key) || it["definition"]!!.lowercase().contains(key) }
        }
        return linkedMapOf(
            "topic" to topic,
            "count" to filtered.size,
            "metrics" to filtered,
            "note" to "金额单位均为元，保留 2 位小数；百分比指标已乘 100"
        )
    }

    // ======================= 新品上架（罗盘首上架时间） =======================

    fun newArrivals(
        days: Int?,
        startDate: LocalDate?,
        endDate: LocalDate?,
        warehouses: List<String>?,
        salesDays: Int?,
        sortBy: String?,
        limit: Int?
    ): Map<String, Any?> {
        val shelfRange = runCatching { insightsMapper.selectShelfRange() }.getOrNull()
        val span = resolveRange(days, startDate, endDate, DEFAULT_NEW_ARRIVAL_DAYS, shelfRange?.latest)
        val filter = warehouseFilter(warehouses)
        val fetchLimit = SHELF_FETCH_LIMIT
        val rows = insightsMapper.selectShelfRows(
            span.start.atStartOfDay(),
            span.end.plusDays(1).atStartOfDay(),
            filter.rules,
            filter.warehouses,
            fetchLimit
        )
        if (rows.isEmpty()) {
            return linkedMapOf(
                "startDate" to span.start.toString(),
                "endDate" to span.end.toString(),
                "warehouses" to filter.warehouses.ifEmpty { listOf("全部") },
                "totalMsns" to 0,
                "totalStyles" to 0,
                "styles" to emptyList<Any>(),
                "notes" to listOf("该区间内罗盘无「首次上架」记录（检查仓库筛选或扩大日期区间）")
            )
        }

        val styleIndex = LinkedHashMap<String, StyleAgg>()
        rows.forEach { row ->
            val osn = row.osn?.trim()?.takeIf { it.isNotEmpty() }
            val key = osn ?: row.msn
            val agg = styleIndex.getOrPut(key) { StyleAgg(key, osn) }
            agg.msns.add(row.msn)
            row.firstShelfTime?.toLocalDate()?.let { date ->
                if (agg.firstShelf == null || date.isBefore(agg.firstShelf)) agg.firstShelf = date
            }
            if (agg.productName.isNullOrBlank()) agg.productName = row.productName
            if (agg.imageUrl.isNullOrBlank()) agg.imageUrl = row.imageUrl
            if (agg.categoryName.isNullOrBlank()) agg.categoryName = row.categoryName
            if (agg.warehouse == null) agg.warehouse = warehouseOf(row.msn, filter.rules)
        }
        enrichWithProduct(styleIndex.values)

        val latestStatDate = compassAnalysisMapper.selectMaxStatDate()
        val salesEnd = if (latestStatDate != null && latestStatDate.isBefore(span.end)) latestStatDate else span.end
        val salesSpanDays = (salesDays ?: DEFAULT_SALES_WINDOW_DAYS).coerceIn(1, MAX_RANGE_DAYS)
        val salesStart = salesEnd.minusDays((salesSpanDays - 1).toLong())
        val allMsns = styleIndex.values.flatMap { it.msns }.distinct()
        val salesMap = if (allMsns.size <= SALES_OVERLAY_LIMIT) {
            loadMsnSales(salesStart, salesEnd, allMsns)
        } else {
            emptyMap()
        }
        styleIndex.values.forEach { it.attachSales(salesMap) }

        val sorted = sortStyles(styleIndex.values.toList(), sortBy)
        val outputLimit = (limit ?: DEFAULT_NEW_ARRIVAL_LIMIT).coerceIn(1, MAX_NEW_ARRIVAL_LIMIT)
        val items = sorted.take(outputLimit).map { it.toItem(salesSpanDays) }

        val notes = mutableListOf(
            "新品口径：罗盘导出的首次上架时间（compass_msn_shelf.first_shelf_time）落在 ${span.start}~${span.end} 的货号，按款号聚合",
            "销售表现窗口：${salesStart}~${salesEnd}（${salesSpanDays} 天，罗盘最新数据日 $latestStatDate）"
        )
        if (rows.size >= fetchLimit) notes.add("命中上架记录超过 $fetchLimit 条，仅统计最近 $fetchLimit 个货号")
        if (salesMap.isEmpty() && allMsns.size > SALES_OVERLAY_LIMIT) notes.add("上架货号过多，未附加销售表现")

        return linkedMapOf(
            "startDate" to span.start.toString(),
            "endDate" to span.end.toString(),
            "warehouses" to filter.warehouses.ifEmpty { listOf("全部") },
            "totalMsns" to rows.size,
            "totalStyles" to styleIndex.size,
            "returnedStyles" to items.size,
            "salesWindow" to linkedMapOf("startDate" to salesStart.toString(), "endDate" to salesEnd.toString()),
            "summary" to linkedMapOf(
                "salesQty" to styleIndex.values.sumOf { it.salesQty },
                "salesAmount" to styleIndex.values.fold(BigDecimal.ZERO) { acc, s -> acc.add(s.salesAmount) },
                "activeMsns" to styleIndex.values.sumOf { it.activeMsns }
            ),
            "styles" to items,
            "notes" to notes
        )
    }

    private fun loadMsnSales(
        startDate: LocalDate,
        endDate: LocalDate,
        msns: List<String>
    ): Map<String, McpMsnSalesRow> = msns.chunked(SQL_IN_CHUNK)
        .flatMap { insightsMapper.selectMsnSales(startDate, endDate, it) }
        .associateBy { it.msn }

    private fun enrichWithProduct(styles: Collection<StyleAgg>) {
        val missing = styles
            .filter { it.osn == null || it.productName.isNullOrBlank() }
            .flatMap { it.msns }
            .distinct()
            .take(SQL_IN_CHUNK)
        if (missing.isEmpty()) return
        val products = runCatching {
            productMapper.selectList(QueryWrapper<ProductEntity>().`in`("msn", missing))
        }.getOrNull().orEmpty()
        if (products.isEmpty()) return
        val byMsn = products.associateBy { it.msn }
        styles.forEach { style ->
            val product = style.msns.firstNotNullOfOrNull { byMsn[it] } ?: return@forEach
            if (style.osn == null) style.osn = product.osn.takeIf { it.isNotBlank() }
            if (style.productName.isNullOrBlank()) style.productName = product.name.takeIf { it.isNotBlank() }
            if (style.categoryName.isNullOrBlank()) style.categoryName = product.category.takeIf { it.isNotBlank() }
        }
    }

    private fun sortStyles(styles: List<StyleAgg>, sortBy: String?): List<StyleAgg> =
        when (sortBy?.trim()?.lowercase()) {
            "salesamount", "amount" -> styles.sortedByDescending { it.salesAmount }
            "salesqty", "qty" -> styles.sortedByDescending { it.salesQty }
            "activedays" -> styles.sortedByDescending { it.msns.size }
            else -> styles.sortedByDescending { it.firstShelf ?: LocalDate.MIN }
        }

    // ======================= 品类趋势（含分仓） =======================

    fun categoryTrend(
        category: String?,
        categories: List<String>?,
        warehouses: List<String>?,
        days: Int?,
        startDate: LocalDate?,
        endDate: LocalDate?,
        compare: String?,
        topLimit: Int?
    ): Map<String, Any?> {
        val resolved = resolveCategories(category, categories)
        val span = resolveRange(days, startDate, endDate, DEFAULT_TREND_DAYS, null)
        val filter = warehouseFilter(warehouses, fallbackMain = true)
        val useDateIndex = span.days <= DATE_INDEX_MAX_DAYS
        val compareMode = normalizeCompare(compare)
        val categoriesParam = resolved.takeIf { it.isNotEmpty() }

        val currentRows = insightsMapper.selectCategoryDailyRows(
            span.start, span.end, useDateIndex, filter.rules, filter.warehouses, categoriesParam
        )
        val current = metricsOf(currentRows)

        val prevSpan = span.start.minusDays(span.days.toLong()) to span.start.minusDays(1)
        val lastYearStart = span.start.minusYears(1)
        val lastYearEnd = span.end.minusYears(1)
        val prev = if (compareMode == "prev" || compareMode == "both") {
            metricsOf(
                insightsMapper.selectCategoryDailyRows(
                    prevSpan.first, prevSpan.second, useDateIndex, filter.rules, filter.warehouses, categoriesParam
                )
            )
        } else null
        val lastYear = if (compareMode == "lastYear" || compareMode == "both") {
            metricsOf(
                insightsMapper.selectCategoryDailyRows(
                    lastYearStart, lastYearEnd, useDateIndex, filter.rules, filter.warehouses, categoriesParam
                )
            )
        } else null

        val topProducts = runCatching {
            compassAnalysisService.products(
                days = null,
                startDate = span.start,
                endDate = span.end,
                warehouses = filter.warehouses,
                categories = categoriesParam,
                granularity = "osn",
                sortBy = "salesAmount",
                sortOrder = "desc",
                pageNum = 1,
                pageSize = (topLimit ?: DEFAULT_TOP_PRODUCTS).coerceIn(1, MAX_TOP_PRODUCTS).toLong()
            )
        }.getOrNull()?.rows.orEmpty().map { item ->
            linkedMapOf(
                "osn" to item.osn,
                "msn" to item.msn,
                "productName" to item.productName,
                "warehouse" to item.warehouse,
                "salesQty" to item.salesQty,
                "salesAmount" to item.salesAmount,
                "avgPrice" to item.avgPrice,
                "clickRate" to item.clickRate,
                "conversionRate" to item.conversionRate,
                "shareOfCategory" to share(item.salesAmount, current.amount)
            )
        }

        val notes = mutableListOf(
            "品类口径：罗盘三级类目 ${resolved.joinToString("、")}；仓库按货号前缀匹配",
            if (current.isEmpty()) "该品类在所选仓库/区间内暂无销售数据" else "趋势粒度按区间长度自动选择：≤31 天按日、≤120 天按周、更长为按月"
        )

        return linkedMapOf(
            "categoryKeyword" to category,
            "resolvedCategories" to resolved,
            "warehouses" to filter.warehouses.ifEmpty { listOf("全部") },
            "startDate" to span.start.toString(),
            "endDate" to span.end.toString(),
            "days" to span.days,
            "compareMode" to compareMode,
            "current" to metricView(current, null),
            "prevPeriod" to prev?.let {
                linkedMapOf(
                    "startDate" to prevSpan.first.toString(),
                    "endDate" to prevSpan.second.toString(),
                    "metrics" to metricView(it, current)
                )
            },
            "lastYearPeriod" to lastYear?.let {
                linkedMapOf(
                    "startDate" to lastYearStart.toString(),
                    "endDate" to lastYearEnd.toString(),
                    "metrics" to metricView(it, current)
                )
            },
            "trendGranularity" to trendGranularity(span.days),
            "trend" to buildTrend(currentRows, span),
            "topProducts" to topProducts,
            "notes" to notes
        )
    }

    // ======================= 分仓 × 分月报表 =======================

    fun monthlyReport(
        startDate: LocalDate?,
        endDate: LocalDate?,
        months: Int?,
        warehouses: List<String>?,
        categories: List<String>?
    ): Map<String, Any?> {
        val latest = compassAnalysisMapper.selectMaxStatDate() ?: LocalDate.now()
        val end = endDate ?: latest
        val start = startDate
            ?: end.withDayOfMonth(1).minusMonths(((months ?: DEFAULT_MONTHS) - 1).toLong())
        require(!start.isAfter(end)) { "开始日期不能晚于结束日期" }
        val spanDays = ChronoUnit.DAYS.between(start, end).toInt() + 1
        require(spanDays <= MAX_RANGE_DAYS) { "日期区间不能超过 $MAX_RANGE_DAYS 天" }

        val filter = warehouseFilter(warehouses)
        val selectedCategories = categories.orEmpty()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .ifEmpty { null }
        val rows = insightsMapper.selectMonthlyWarehouseRows(
            start, end, filter.rules, filter.warehouses, selectedCategories
        )

        val monthKeys = generateSequence(YearMonth.from(start)) { it.plusMonths(1) }
            .takeWhile { !it.isAfter(YearMonth.from(end)) }
            .map { it.toString() }
            .toList()
        val monthSet = monthKeys.toSet()

        val byMonth = LinkedHashMap<String, SalesReject>()
        monthKeys.forEach { byMonth[it] = SalesReject() }
        val byWarehouse = LinkedHashMap<String, SalesReject>()
        val detail = mutableListOf<Map<String, Any?>>()
        rows.filter { it.month in monthSet }.forEach { row ->
            val monthAgg = byMonth.getOrPut(row.month) { SalesReject() }
            monthAgg.add(row)
            byWarehouse.getOrPut(row.warehouse) { SalesReject() }.add(row)
            detail.add(
                linkedMapOf(
                    "month" to row.month,
                    "warehouse" to row.warehouse,
                    "salesQty" to row.salesQty,
                    "salesAmount" to row.salesAmount,
                    "rejectQty" to row.rejectQty,
                    "rejectAmount" to row.rejectAmount,
                    "rejectRate" to percent(row.rejectQty, row.salesQty),
                    "rejectAmountRate" to share(row.rejectAmount, row.salesAmount)
                )
            )
        }

        val summary = SalesReject()
        byWarehouse.values.forEach { summary.merge(it) }
        val totalAmount = summary.amount

        return linkedMapOf(
            "startDate" to start.toString(),
            "endDate" to end.toString(),
            "months" to monthKeys,
            "warehouses" to byWarehouse.keys.toList(),
            "summary" to summary.view(),
            "byMonth" to byMonth.map { (month, agg) -> linkedMapOf("month" to month) + agg.view() },
            "byWarehouse" to byWarehouse.map { (warehouse, agg) ->
                linkedMapOf(
                    "warehouse" to warehouse,
                    "salesShare" to share(agg.amount, totalAmount)
                ) + agg.view()
            },
            "rows" to detail,
            "notes" to listOf(
                "拒退金额取自罗盘 reject_amount、拒退数量 reject_qty，按统计日期汇总；金额单位元",
                "仓库按货号(msn)前缀最长匹配，未匹配归「未配置」；主仓是内置仓库组",
                "支持任意历史区间与跨年，数据截止日 $latest"
            )
        )
    }

    // ======================= 拒退分析 =======================

    /**
     * 拒退分析（唯品会）：一次扫描按日 × 仓库汇总，再在应用层得出汇总/分仓/趋势；
     * 长区间自动按月或周收敛趋势点，避免返回数百个日点。
     */
    fun rejectReport(
        days: Int?,
        startDate: LocalDate?,
        endDate: LocalDate?,
        warehouses: List<String>?,
        topLimit: Int?
    ): Map<String, Any?> {
        val latest = compassAnalysisMapper.selectMaxStatDate()
        val span = resolveRange(days, startDate, endDate, DEFAULT_TREND_DAYS, latest)
        val filter = warehouseFilter(warehouses)
        val rows = insightsMapper.selectDailyWarehouseRejectRows(
            span.start, span.end, filter.rules, filter.warehouses
        )

        val summary = SalesReject()
        val byWarehouse = LinkedHashMap<String, SalesReject>()
        rows.forEach { row ->
            summary.addReject(row)
            byWarehouse.getOrPut(row.warehouse) { SalesReject() }.addReject(row)
        }
        val totalRejectAmount = summary.rejectAmount

        val grain = trendGranularity(span.days)
        val buckets = LinkedHashMap<String, SalesReject>()
        rows.forEach { row ->
            val date = row.statDate ?: return@forEach
            val key = when (grain) {
                "week" -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()
                "month" -> YearMonth.from(date).toString()
                else -> date.toString()
            }
            buckets.getOrPut(key) { SalesReject() }.addReject(row)
        }

        val limit = (topLimit ?: DEFAULT_TOP_REJECT).coerceIn(1, MAX_TOP_REJECT)
        val topRows = runCatching {
            insightsMapper.selectRejectMsnRows(span.start, span.end, filter.rules, filter.warehouses, limit)
        }.getOrDefault(emptyList())
        val meta = if (topRows.isEmpty()) {
            emptyMap()
        } else {
            runCatching { compassAnalysisMapper.selectMsnMetaRows(topRows.map { it.msn }) }
                .getOrDefault(emptyList())
                .associateBy { it.msn }
        }

        return linkedMapOf(
            "startDate" to span.start.toString(),
            "endDate" to span.end.toString(),
            "days" to span.days,
            "warehouses" to filter.warehouses.ifEmpty { listOf("全部") },
            "summary" to summary.view(),
            "trendGranularity" to grain,
            "trend" to buckets.map { (label, agg) -> linkedMapOf("label" to label) + agg.view() },
            "byWarehouse" to byWarehouse.entries
                .sortedByDescending { it.value.rejectAmount }
                .map { (warehouse, agg) ->
                    linkedMapOf(
                        "warehouse" to warehouse,
                        "rejectShare" to share(agg.rejectAmount, totalRejectAmount)
                    ) + agg.view()
                },
            "topMsns" to topRows.map { row ->
                linkedMapOf(
                    "msn" to row.msn,
                    "osn" to meta[row.msn]?.osn,
                    "productName" to meta[row.msn]?.productName,
                    "imageUrl" to meta[row.msn]?.imageUrl,
                    "categoryName" to meta[row.msn]?.categoryName,
                    "warehouse" to warehouseOf(row.msn, filter.rules),
                    "rejectQty" to row.rejectQty,
                    "rejectAmount" to row.rejectAmount,
                    "rejectAmountShare" to share(row.rejectAmount, totalRejectAmount)
                )
            },
            "notes" to listOf(
                "拒退数量/金额取自罗盘 reject_qty、reject_amount，按统计日期汇总；金额单位元",
                "TOP 货号按拒退金额降序，只列有拒退的货号",
                "趋势粒度：≤31 天按日、≤120 天按周、更长为按月",
                "支持任意历史区间与跨年，数据截止日 $latest"
            )
        )
    }

    // ======================= 单款全景 =======================

    fun style360(osn: String?, msn: String?, days: Int?): Map<String, Any?> {
        val styleNo = osn?.trim()?.takeIf { it.isNotEmpty() }
        val code = msn?.trim()?.takeIf { it.isNotEmpty() }
        require(styleNo != null || code != null) { "请提供 osn（款号）或 msn（货号）" }
        val windowDays = (days ?: DEFAULT_TREND_DAYS).coerceIn(1, MAX_RANGE_DAYS)

        var resolvedOsn = styleNo
        var resolvedMsn = code
        val result = linkedMapOf<String, Any?>(
            "query" to linkedMapOf("osn" to styleNo, "msn" to code, "days" to windowDays)
        )

        val product = runCatching {
            when {
                styleNo != null -> productMapper.selectList(
                    QueryWrapper<ProductEntity>().eq("osn", styleNo).last("LIMIT 1")
                ).firstOrNull()
                else -> productMapper.selectList(
                    QueryWrapper<ProductEntity>().eq("msn", code).last("LIMIT 1")
                ).firstOrNull()
            }
        }.getOrNull()
        if (product != null) {
            resolvedOsn = resolvedOsn ?: product.osn
            resolvedMsn = resolvedMsn ?: product.msn
            result["product"] = productView(product)
            runCatching { productService.getDetail(product.id!!) }.getOrNull()?.let { detail ->
                result["productDetail"] = linkedMapOf(
                    "colors" to detail.colors,
                    "sizes" to detail.sizes,
                    "skuCount" to detail.skus.size,
                    "skus" to detail.skus.take(MAX_SKU_OUTPUT).map { sku ->
                        linkedMapOf(
                            "color" to sku.color,
                            "size" to sku.size,
                            "barcode" to sku.barcode,
                            "msn" to sku.msn,
                            "salePrice" to sku.salePrice,
                            "marketPrice" to sku.marketPrice,
                            "stock" to sku.stock,
                            "status" to sku.status
                        )
                    }
                )
            }
        }
        if (resolvedMsn == null && resolvedOsn != null) {
            resolvedMsn = runCatching { compassAnalysisMapper.selectOsnMetaRow(resolvedOsn!!)?.msn }.getOrNull()
        }

        result["vip"] = runCatching { vipSection(resolvedMsn, resolvedOsn, windowDays) }
            .getOrElse { mapOf<String, Any?>("error" to (it.message ?: "唯品会数据查询失败")) }
        result["aikucun"] = runCatching { aikucunSection(resolvedOsn, resolvedMsn, windowDays) }
            .getOrElse { mapOf<String, Any?>("error" to (it.message ?: "爱库存数据查询失败")) }
        result["inventory"] = runCatching { inventorySection(resolvedOsn, resolvedMsn) }
            .getOrElse { mapOf<String, Any?>("error" to (it.message ?: "库存查询失败")) }
        result["resolved"] = linkedMapOf("osn" to resolvedOsn, "msn" to resolvedMsn)
        return result
    }

    private fun productView(product: ProductEntity): Map<String, Any?> = linkedMapOf(
        "id" to product.id,
        "osn" to product.osn,
        "msn" to product.msn,
        "productCode" to product.productCode,
        "spuId" to product.spuId,
        "name" to product.name,
        "category" to product.category,
        "brandName" to product.brandName,
        "status" to product.status,
        "marketPrice" to product.marketPrice,
        "salePrice" to product.salePrice,
        "seasons" to product.seasons,
        "tags" to product.tags,
        "createTime" to product.createTime?.toString()
    )

    private fun vipSection(msn: String?, osn: String?, windowDays: Int): Map<String, Any?> {
        val latest = compassAnalysisMapper.selectMaxStatDate()
            ?: return mapOf("note" to "罗盘暂无销售数据")
        val end = latest
        val start = end.minusDays((windowDays - 1).toLong())
        val rules = warehouseRules()
        val rows = compassAnalysisMapper.selectProductDailyRows(
            start, end, rules, emptyList(), msn, if (msn == null) osn else null
        )
        val metrics = Metrics()
        rows.forEach { row ->
            metrics.qty += row.salesQty
            metrics.amount = metrics.amount.add(row.salesAmount)
            metrics.exposure += row.exposureUv
            metrics.detail += row.detailUv
            metrics.customer += row.customerCount
        }
        val shelfDate = msn?.let { code ->
            runCatching { compassMsnShelfMapper.selectByMsns(listOf(code)).firstOrNull()?.firstShelfTime?.toLocalDate() }
                .getOrNull()
        }
        var metaOsn: String? = osn
        var metaMsn: String? = msn
        var metaName: String? = null
        var metaCategory: String? = null
        if (msn != null) {
            val meta = runCatching { compassAnalysisMapper.selectMsnMetaRows(listOf(msn)).firstOrNull() }.getOrNull()
            if (meta != null) {
                metaOsn = meta.osn ?: metaOsn
                metaMsn = meta.msn.ifBlank { metaMsn }
                metaName = meta.productName
                metaCategory = meta.categoryName
            }
        } else if (osn != null) {
            val meta = runCatching { compassAnalysisMapper.selectOsnMetaRow(osn) }.getOrNull()
            if (meta != null) {
                metaOsn = meta.osn ?: metaOsn
                metaMsn = meta.msn ?: metaMsn
                metaName = meta.productName
                metaCategory = meta.categoryName
            }
        }
        val result = linkedMapOf<String, Any?>(
            "window" to linkedMapOf("startDate" to start.toString(), "endDate" to end.toString(), "days" to windowDays),
            "osn" to metaOsn,
            "msn" to metaMsn,
            "productName" to metaName,
            "categoryName" to metaCategory,
            "warehouse" to metaMsn?.let { warehouseOf(it, rules) },
            "firstShelfDate" to shelfDate?.toString(),
            "summary" to metrics.view(null),
            "daily" to rows.map { row ->
                linkedMapOf(
                    "statDate" to row.statDate?.toString(),
                    "salesQty" to row.salesQty,
                    "salesAmount" to row.salesAmount,
                    "avgPrice" to ratio(row.salesAmount, row.salesQty.toBigDecimal()),
                    "exposureUv" to row.exposureUv,
                    "detailUv" to row.detailUv,
                    "customerCount" to row.customerCount
                )
            }
        )
        if (rows.isEmpty()) result["note"] = "该货号/款号在最近 $windowDays 天罗盘无销售记录"
        return result
    }

    private fun aikucunSection(osn: String?, msn: String?, windowDays: Int): Map<String, Any?> {
        val platformProducts = when {
            osn != null -> aikucunProductMapper.selectList(
                QueryWrapper<AikucunProductEntity>().eq("mer_style_no", osn)
            )
            msn != null -> aikucunProductMapper.selectList(
                QueryWrapper<AikucunProductEntity>().eq("item_code", msn)
            )
            else -> emptyList()
        }
        val today = LocalDate.now()
        val start = today.minusDays((windowDays - 1).toLong())
        val sales = when {
            osn != null -> aikucunSalesAnalyticsService.products(
                start, today, 1, 20, null, null, listOf(osn), null, "salesAmount"
            )
            msn != null -> aikucunSalesAnalyticsService.products(
                start, today, 1, 20, null, null, null, listOf(msn), "salesAmount"
            )
            else -> null
        }
        val publishRecords = osn?.let {
            aikucunPublishRecordMapper.selectList(
                QueryWrapper<AikucunPublishRecordEntity>()
                    .eq("osn", it)
                    .orderByDesc("create_time")
                    .last("LIMIT 5")
            )
        }.orEmpty()

        return linkedMapOf(
            "uploaded" to platformProducts.isNotEmpty(),
            "platformProductCount" to platformProducts.size,
            "platformProducts" to platformProducts.take(MAX_AIKUCUN_PRODUCT_OUTPUT).map { product ->
                linkedMapOf(
                    "itemCode" to product.itemCode,
                    "prodName" to product.prodName,
                    "merStyleNo" to product.merStyleNo,
                    "brandName" to product.brandName,
                    "category" to listOfNotNull(
                        product.firstCategoryName?.takeIf { it.isNotBlank() },
                        product.secondCategoryName?.takeIf { it.isNotBlank() },
                        product.categoryName?.takeIf { it.isNotBlank() }
                    ).joinToString(" / "),
                    "shelfStatus" to product.shelfStatus,
                    "auditStatus" to product.auditStatus,
                    "auditRemark" to product.auditRemark,
                    "platformCreatedTime" to product.platformCreatedTime?.toString(),
                    "platformUpdatedTime" to product.platformUpdatedTime?.toString()
                )
            },
            "salesWindow" to linkedMapOf("startDate" to start.toString(), "endDate" to today.toString()),
            "sales" to sales?.rows.orEmpty(),
            "salesTotal" to sales?.total,
            "publishRecords" to publishRecords.map { record ->
                linkedMapOf(
                    "status" to record.status,
                    "itemCode" to record.itemCode,
                    "errorMessage" to record.errorMessage,
                    "imageCount" to record.imageCount,
                    "skuCount" to record.skuCount,
                    "createTime" to record.createTime?.toString()
                )
            },
            "note" to if (platformProducts.isEmpty() && publishRecords.isEmpty()) {
                "爱库存平台商品表与发布记录均无该款，判定为未上传"
            } else {
                "上传判定以 aikucun_product 平台商品表为准；shelfStatus/auditStatus 为平台原值"
            }
        )
    }

    private fun inventorySection(osn: String?, msn: String?): Map<String, Any?> {
        val keyword = msn ?: osn ?: return emptyMap()
        val page = stockoutForecastService.page(
            pageNum = 1L,
            pageSize = 50L,
            windowDays = 7,
            keyword = null,
            osn = osn?.let { listOf(it) },
            msn = msn?.let { listOf(it) },
            category = null,
            status = null,
            sortBy = null,
            sortOrder = null,
            warehouse = null
        )
        val rows = page.records.filter { record ->
            (msn != null && record.msn == msn) || (msn == null && osn != null && record.osn == osn)
        }
        return linkedMapOf(
            "summary" to page.summary,
            "rows" to rows.take(MAX_INVENTORY_OUTPUT),
            "note" to "库存 = 箱净库存 + 云仓可售；售罄天数按近 7 天日销估算"
        )
    }

    // ======================= 爱库存订单状态 =======================

    fun aikucunOrderStatus(startDate: LocalDate?, endDate: LocalDate?): Map<String, Any?> {
        val latest = platformTimelineMapper.selectAikucunDateRange().latest ?: LocalDate.now()
        val span = resolveRange(null, startDate, endDate, DEFAULT_AIKUCUN_DAYS, latest)
        val overview = aikucunSalesAnalyticsService.overview(span.start, span.end)
        val statusLabels = mapOf(
            1 to "待发货",
            2 to "已发货",
            3 to "已取消（非退款原因）",
            6 to "售后退款（已计入销售额，退款单独统计）",
            21 to "部分发货"
        )
        val cancelAmount = overview.grossSalesAmount.subtract(overview.salesAmount)
        return linkedMapOf(
            "startDate" to span.start.toString(),
            "endDate" to span.end.toString(),
            "days" to span.days,
            "overview" to linkedMapOf(
                "orderCount" to overview.orderCount,
                "buyerCount" to overview.buyerCount,
                "productCount" to overview.productCount,
                "quantity" to overview.quantity,
                "salesAmount" to overview.salesAmount,
                "avgOrderAmount" to overview.avgOrderAmount,
                "avgItemPrice" to overview.avgItemPrice,
                "refundAmount" to overview.refundAmount,
                "grossSalesAmount" to overview.grossSalesAmount,
                "grossQuantity" to overview.grossQuantity,
                "canceledSalesAmount" to cancelAmount.takeIf { it.signum() > 0 }
            ),
            "statusDistribution" to overview.statusDistribution.map { point ->
                linkedMapOf(
                    "status" to point.status,
                    "label" to (statusLabels[point.status] ?: "其他状态(${point.status})"),
                    "orderCount" to point.orderCount,
                    "salesAmount" to point.salesAmount
                )
            },
            "notes" to listOf(
                "取消口径：订单 status=3 或商品行 sku_order_status 6/7，且取消原因不含\u201c退\u201d；取消订单不计销售额/销量",
                "售后退款：取消原因含\u201c退\u201d，销售额照常计入，退款金额单独统计",
                "时间口径：按下单时间 order_create_time（左闭右开），覆盖 ${span.start}~${span.end}"
            )
        )
    }

    // ======================= 爱库存上架（发布）状态 =======================

    fun aikucunPublishStatus(osn: String?, itemCode: String?): Map<String, Any?> {
        val styleNo = osn?.trim()?.takeIf { it.isNotEmpty() }
        val code = itemCode?.trim()?.takeIf { it.isNotEmpty() }
        require(styleNo != null || code != null) { "请提供 osn（款号）或 itemCode（平台商品ID）" }

        val products = when {
            styleNo != null -> aikucunProductMapper.selectList(
                QueryWrapper<AikucunProductEntity>().eq("mer_style_no", styleNo)
            )
            else -> aikucunProductMapper.selectList(
                QueryWrapper<AikucunProductEntity>().eq("item_code", code)
            )
        }
        val records = when {
            styleNo != null -> aikucunPublishRecordMapper.selectList(
                QueryWrapper<AikucunPublishRecordEntity>()
                    .eq("osn", styleNo)
                    .orderByDesc("create_time")
                    .last("LIMIT 10")
            )
            else -> aikucunPublishRecordMapper.selectList(
                QueryWrapper<AikucunPublishRecordEntity>()
                    .eq("item_code", code)
                    .orderByDesc("create_time")
                    .last("LIMIT 10")
            )
        }
        return linkedMapOf(
            "osn" to styleNo,
            "itemCode" to code,
            "uploaded" to products.isNotEmpty(),
            "platformProductCount" to products.size,
            "platformProducts" to products.map { product ->
                linkedMapOf(
                    "itemCode" to product.itemCode,
                    "prodName" to product.prodName,
                    "merStyleNo" to product.merStyleNo,
                    "brandName" to product.brandName,
                    "category" to listOfNotNull(
                        product.firstCategoryName?.takeIf { it.isNotBlank() },
                        product.secondCategoryName?.takeIf { it.isNotBlank() },
                        product.categoryName?.takeIf { it.isNotBlank() }
                    ).joinToString(" / "),
                    "shelfStatus" to product.shelfStatus,
                    "auditStatus" to product.auditStatus,
                    "auditRemark" to product.auditRemark,
                    "platformCreatedTime" to product.platformCreatedTime?.toString(),
                    "platformUpdatedTime" to product.platformUpdatedTime?.toString()
                )
            },
            "publishRecords" to records.map { record ->
                linkedMapOf(
                    "status" to record.status,
                    "itemCode" to record.itemCode,
                    "errorMessage" to record.errorMessage,
                    "imageCount" to record.imageCount,
                    "skuCount" to record.skuCount,
                    "createTime" to record.createTime?.toString(),
                    "updateTime" to record.updateTime?.toString()
                )
            },
            "note" to if (products.isEmpty()) {
                "aikucun_product 无记录，判定为未上传爱库存（发布记录仅供参考，不以本地记录判定成功）"
            } else {
                "已上传；上传成功以 aikucun_product 为准，shelfStatus/auditStatus 为平台原值"
            }
        )
    }

    // ======================= 内部工具 =======================

    private data class DateSpan(val start: LocalDate, val end: LocalDate, val days: Int)

    private fun resolveRange(
        days: Int?,
        startDate: LocalDate?,
        endDate: LocalDate?,
        defaultDays: Int,
        anchor: LocalDate?
    ): DateSpan {
        if (startDate != null || endDate != null) {
            val start = startDate ?: endDate!!
            val end = endDate ?: startDate!!
            require(!start.isAfter(end)) { "开始日期不能晚于结束日期" }
            val span = ChronoUnit.DAYS.between(start, end).toInt() + 1
            require(span <= MAX_RANGE_DAYS) { "日期区间不能超过 $MAX_RANGE_DAYS 天" }
            return DateSpan(start, end, span)
        }
        val latest = anchor ?: compassAnalysisMapper.selectMaxStatDate() ?: LocalDate.now()
        val span = (days ?: defaultDays).coerceIn(1, MAX_RANGE_DAYS)
        return DateSpan(latest.minusDays((span - 1).toLong()), latest, span)
    }

    private data class WarehouseFilter(val rules: List<WarehousePrefixRule>, val warehouses: List<String>)

    private fun warehouseRules(): List<WarehousePrefixRule> =
        warehousePrefixConfigService.listAll()
            .map { it.prefix.trim() to it.warehouseName.trim() }
            .filter { it.first.isNotEmpty() && it.second.isNotEmpty() }
            .distinct()
            .sortedByDescending { it.first.length }
            .map { WarehousePrefixRule(it.first, it.second) }

    private fun warehouseFilter(selected: List<String>?, fallbackMain: Boolean = false): WarehouseFilter {
        val rules = warehouseRules()
        val available = rules.map { it.groupName }.toSet()
        val requested = selected.orEmpty()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val warehouses = when {
            requested.isEmpty() -> emptyList()
            else -> requested
                .filter { it in available || it == UNCONFIGURED_WAREHOUSE }
                .ifEmpty { if (fallbackMain) listOf(MAIN_WAREHOUSE) else emptyList() }
        }
        return WarehouseFilter(rules, warehouses)
    }

    private fun warehouseOf(msn: String, rules: List<WarehousePrefixRule>): String =
        rules.firstOrNull { msn.startsWith(it.prefix) }?.groupName ?: UNCONFIGURED_WAREHOUSE

    private fun normalizeCompare(compare: String?): String = when (compare?.trim()?.lowercase()) {
        "prev", "previous" -> "prev"
        "lastyear", "last_year", "year" -> "lastYear"
        "none", "off" -> "none"
        else -> "both"
    }

    private fun resolveCategories(keyword: String?, explicit: List<String>?): List<String> {
        val provided = explicit.orEmpty()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (provided.isNotEmpty()) return provided

        val raw = keyword?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IllegalArgumentException("请提供品类名称或关键词，例如：羽绒服、大衣、裤子")
        val all = allVipCategories()
        val tokens = categoryTokens(raw)
        val exact = all.filter { normalizeCategoryName(it) == normalizeCategoryName(raw) }
        if (exact.isNotEmpty()) return exact
        val matched = all.filter { category ->
            tokens.any { token -> normalizeCategoryName(category).contains(normalizeCategoryName(token)) }
        }
        if (matched.isNotEmpty()) return matched
        val suggestions = all.sorted().take(40).joinToString("、")
        throw IllegalArgumentException("没有匹配「$raw」的三级类目。可用 list_categories 查询；部分现有类目：$suggestions")
    }

    private fun allVipCategories(): List<String> {
        val fromSummary = runCatching { insightsMapper.selectSummaryCategories() }
            .getOrNull().orEmpty()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        return if (fromSummary.isNotEmpty()) {
            fromSummary
        } else {
            compassAnalysisService.productCategories().filter { it.isNotBlank() }
        }
    }

    private fun filterByKeyword(values: List<String>, keyword: String?): List<String> {
        val raw = keyword?.trim()?.takeIf { it.isNotEmpty() } ?: return values
        val tokens = categoryTokens(raw)
        return values.filter { value ->
            tokens.any { token -> value.contains(token, ignoreCase = true) }
        }
    }

    private fun categoryTokens(keyword: String): List<String> {
        val trimmed = keyword.trim()
        val synonyms = CATEGORY_SYNONYMS.entries
            .firstOrNull { trimmed.contains(it.key) }
            ?.value
            .orEmpty()
        return (listOf(trimmed) + synonyms).distinct()
    }

    private fun normalizeCategoryName(value: String): String =
        value.replace(" ", "").replace("／", "/").lowercase()

    private inner class Metrics(
        var qty: Long = 0,
        var amount: BigDecimal = BigDecimal.ZERO,
        var exposure: Long = 0,
        var detail: Long = 0,
        var customer: Long = 0
    ) {
        fun isEmpty(): Boolean = qty == 0L && amount.signum() == 0 && exposure == 0L && detail == 0L
        fun view(previous: Metrics?): Map<String, Any?> = linkedMapOf(
            "salesQty" to qty,
            "salesAmount" to amount,
            "avgPrice" to ratio(amount, BigDecimal.valueOf(qty)),
            "exposureUv" to exposure,
            "detailUv" to detail,
            "customerCount" to customer,
            "clickRate" to percent(detail, exposure),
            "conversionRate" to percent(qty, detail),
            "changes" to previous?.let { prev ->
                linkedMapOf(
                    "salesQty" to change(BigDecimal.valueOf(qty), BigDecimal.valueOf(prev.qty)),
                    "salesAmount" to change(amount, prev.amount),
                    "avgPrice" to change(ratio(amount, BigDecimal.valueOf(qty)), ratio(prev.amount, BigDecimal.valueOf(prev.qty))),
                    "exposureUv" to change(BigDecimal.valueOf(exposure), BigDecimal.valueOf(prev.exposure)),
                    "detailUv" to change(BigDecimal.valueOf(detail), BigDecimal.valueOf(prev.detail)),
                    "customerCount" to change(BigDecimal.valueOf(customer), BigDecimal.valueOf(prev.customer)),
                    "clickRate" to change(percent(detail, exposure), percent(prev.detail, prev.exposure)),
                    "conversionRate" to change(percent(qty, detail), percent(prev.qty, prev.detail))
                )
            }
        )
    }

    /** 分仓分月报表的累加器：销售与拒退同口径汇总 */
    private inner class SalesReject(
        var salesQty: Long = 0,
        var amount: BigDecimal = BigDecimal.ZERO,
        var rejectQty: Long = 0,
        var rejectAmount: BigDecimal = BigDecimal.ZERO
    ) {
        fun add(row: McpMonthlyWarehouseRow) {
            salesQty += row.salesQty
            amount = amount.add(row.salesAmount)
            rejectQty += row.rejectQty
            rejectAmount = rejectAmount.add(row.rejectAmount)
        }

        fun addReject(row: McpRejectDailyRow) {
            salesQty += row.salesQty
            amount = amount.add(row.salesAmount)
            rejectQty += row.rejectQty
            rejectAmount = rejectAmount.add(row.rejectAmount)
        }

        fun merge(other: SalesReject) {
            salesQty += other.salesQty
            amount = amount.add(other.amount)
            rejectQty += other.rejectQty
            rejectAmount = rejectAmount.add(other.rejectAmount)
        }

        fun view(): Map<String, Any?> = linkedMapOf(
            "salesQty" to salesQty,
            "salesAmount" to amount,
            "avgPrice" to ratio(amount, BigDecimal.valueOf(salesQty)),
            "rejectQty" to rejectQty,
            "rejectAmount" to rejectAmount,
            "rejectRate" to percent(rejectQty, salesQty),
            "rejectAmountRate" to share(rejectAmount, amount)
        )
    }

    private fun metricsOf(rows: List<McpCategoryDailyRow>): Metrics {
        val metrics = Metrics()
        rows.forEach { row ->
            metrics.qty += row.salesQty
            metrics.amount = metrics.amount.add(row.salesAmount)
            metrics.exposure += row.exposureUv
            metrics.detail += row.detailUv
            metrics.customer += row.customerCount
        }
        return metrics
    }

    private fun metricView(current: Metrics, previous: Metrics?): Map<String, Any?> = current.view(previous)

    private fun trendGranularity(days: Int): String = when {
        days <= 31 -> "day"
        days <= 120 -> "week"
        else -> "month"
    }

    private fun buildTrend(rows: List<McpCategoryDailyRow>, span: DateSpan): List<Map<String, Any?>> {
        val grain = trendGranularity(span.days)
        val buckets = LinkedHashMap<LocalDate, Metrics>()
        val endByBucket = HashMap<LocalDate, LocalDate>()
        val byDate = rows.associateBy { it.statDate }
        var date = span.start
        while (!date.isAfter(span.end)) {
            val bucketStart = when (grain) {
                "week" -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                "month" -> date.withDayOfMonth(1)
                else -> date
            }
            val bucket = buckets.getOrPut(bucketStart) { Metrics() }
            byDate[date]?.let { row ->
                bucket.qty += row.salesQty
                bucket.amount = bucket.amount.add(row.salesAmount)
                bucket.exposure += row.exposureUv
                bucket.detail += row.detailUv
                bucket.customer += row.customerCount
            }
            endByBucket[bucketStart] = date
            date = date.plusDays(1)
        }
        return buckets.entries.map { (bucketStart, metrics) ->
            val bucketEnd = minOf(endByBucket[bucketStart] ?: bucketStart, span.end)
            linkedMapOf(
                "label" to when (grain) {
                    "week" -> "${bucketStart.format(MONTH_DAY)}~${bucketEnd.format(MONTH_DAY)}"
                    "month" -> YearMonth.from(bucketStart).toString()
                    else -> bucketStart.toString()
                },
                "startDate" to bucketStart.toString(),
                "endDate" to bucketEnd.toString(),
                "salesQty" to metrics.qty,
                "salesAmount" to metrics.amount,
                "avgPrice" to ratio(metrics.amount, BigDecimal.valueOf(metrics.qty)),
                "exposureUv" to metrics.exposure,
                "detailUv" to metrics.detail,
                "customerCount" to metrics.customer
            )
        }
    }

    private inner class StyleAgg(val key: String, var osn: String?) {
        val msns = LinkedHashSet<String>()
        var productName: String? = null
        var imageUrl: String? = null
        var categoryName: String? = null
        var warehouse: String? = null
        var firstShelf: LocalDate? = null
        var salesQty: Long = 0
        var salesAmount: BigDecimal = BigDecimal.ZERO
        var activeMsns: Int = 0

        fun attachSales(map: Map<String, McpMsnSalesRow>) {
            msns.forEach { msn ->
                val row = map[msn] ?: return@forEach
                salesQty += row.salesQty
                salesAmount = salesAmount.add(row.salesAmount)
                if (row.salesQty > 0) activeMsns++
            }
        }

        fun toItem(salesWindowDays: Int): Map<String, Any?> = linkedMapOf(
            "osn" to (osn ?: key),
            "productName" to productName,
            "imageUrl" to imageUrl,
            "categoryName" to (categoryName?.takeIf { it.isNotBlank() } ?: "未分类"),
            "warehouse" to warehouse,
            "firstShelfDate" to firstShelf?.toString(),
            "msnCount" to msns.size,
            "msns" to msns.take(10).toList(),
            "salesQty" to salesQty,
            "salesAmount" to salesAmount,
            "avgPrice" to ratio(salesAmount, BigDecimal.valueOf(salesQty)),
            "activeMsns" to activeMsns,
            "salesWindowDays" to salesWindowDays
        )
    }

    // ======================= 计算辅助 =======================

    private fun ratio(amount: BigDecimal, divisor: BigDecimal): BigDecimal =
        if (divisor <= BigDecimal.ZERO) BigDecimal.ZERO
        else amount.divide(divisor, 2, RoundingMode.HALF_UP)

    private fun percent(numerator: Long, denominator: Long): BigDecimal =
        if (denominator <= 0L) BigDecimal.ZERO
        else BigDecimal.valueOf(numerator).multiply(BigDecimal.valueOf(100))
            .divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP)

    private fun share(amount: BigDecimal, total: BigDecimal): BigDecimal =
        if (total <= BigDecimal.ZERO) BigDecimal.ZERO
        else amount.multiply(BigDecimal.valueOf(100))
            .divide(total, 1, RoundingMode.HALF_UP)

    private fun change(current: BigDecimal, previous: BigDecimal): BigDecimal? =
        if (previous <= BigDecimal.ZERO) null
        else current.subtract(previous).multiply(BigDecimal.valueOf(100))
            .divide(previous, 2, RoundingMode.HALF_UP)

    companion object {
        private const val MAIN_WAREHOUSE = "主仓"
        private const val UNCONFIGURED_WAREHOUSE = "未配置"
        private const val DEFAULT_NEW_ARRIVAL_DAYS = 30
        private const val DEFAULT_SALES_WINDOW_DAYS = 30
        private const val DEFAULT_TREND_DAYS = 14
        private const val DEFAULT_AIKUCUN_DAYS = 30
        private const val DEFAULT_MONTHS = 12
        private const val DEFAULT_NEW_ARRIVAL_LIMIT = 30
        private const val MAX_NEW_ARRIVAL_LIMIT = 200
        private const val DEFAULT_TOP_PRODUCTS = 10
        private const val MAX_TOP_PRODUCTS = 50
        private const val DEFAULT_TOP_REJECT = 20
        private const val MAX_TOP_REJECT = 50
        private const val MAX_RANGE_DAYS = 3700
        private const val DATE_INDEX_MAX_DAYS = 31
        private const val SHELF_FETCH_LIMIT = 5000
        private const val SALES_OVERLAY_LIMIT = 800
        private const val SQL_IN_CHUNK = 500
        private const val MAX_CATEGORY_OUTPUT = 200
        private const val MAX_SKU_OUTPUT = 300
        private const val MAX_AIKUCUN_PRODUCT_OUTPUT = 20
        private const val MAX_INVENTORY_OUTPUT = 30

        private val MONTH_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd")

        /** 口语化品类词到罗盘三级类目常见写法的映射 */
        private val CATEGORY_SYNONYMS = mapOf(
            "羽绒" to listOf("羽绒"),
            "棉服" to listOf("棉服", "棉衣", "棉袄"),
            "大衣" to listOf("大衣", "呢子", "毛呢"),
            "外套" to listOf("外套", "夹克", "风衣"),
            "毛衣" to listOf("毛衣", "针织"),
            "针织" to listOf("针织", "毛衣"),
            "卫衣" to listOf("卫衣"),
            "衬衫" to listOf("衬衫", "衬衣"),
            "T恤" to listOf("T恤", "T恤衫", "短袖"),
            "短袖" to listOf("短袖", "T恤"),
            "裤" to listOf("裤"),
            "裙" to listOf("裙"),
            "马甲" to listOf("马甲", "背心"),
            "防晒" to listOf("防晒"),
            "冲锋" to listOf("冲锋")
        )

        private val METRIC_DEFINITIONS: List<Map<String, String>> = listOf(
            mapOf("metric" to "销售额", "platform" to "唯品会/爱库存", "definition" to "唯品会=罗盘 sales_amount 汇总；爱库存=商品行实付金额 real_pay_amount 汇总（未扣退款）。单位元，保留 2 位小数"),
            mapOf("metric" to "销量", "platform" to "唯品会/爱库存", "definition" to "唯品会=罗盘 sales_qty；爱库存=sku_num（取消行不计）"),
            mapOf("metric" to "曝光UV / 商详UV", "platform" to "唯品会", "definition" to "罗盘曝光人数与进入商详页人数"),
            mapOf("metric" to "点击率", "platform" to "唯品会", "definition" to "商详UV / 曝光UV，百分比"),
            mapOf("metric" to "成交转化率", "platform" to "唯品会", "definition" to "销量 / 商详UV，百分比"),
            mapOf("metric" to "加购率", "platform" to "唯品会", "definition" to "加购UV / 商详UV，百分比"),
            mapOf("metric" to "件单价 / 客单价", "platform" to "全平台", "definition" to "件单价=销售额/销量；客单价=销售额/客户数"),
            mapOf("metric" to "动销率", "platform" to "唯品会", "definition" to "区间内有销量的货号数 / 在架货号数，百分比"),
            mapOf("metric" to "拒退率", "platform" to "唯品会", "definition" to "拒退数量 / 销量（罗盘导入的拒退字段）"),
            mapOf("metric" to "首次上架时间 / 新品上架", "platform" to "唯品会", "definition" to "compass_msn_shelf.first_shelf_time（罗盘导出字段）。新品上架=该时间落在查询区间内的货号，按款号聚合"),
            mapOf("metric" to "新品动销", "platform" to "唯品会", "definition" to "首次出现在罗盘的首个统计日落在上新批次区间内的货号，再看区间销量是否>0（vip_new_products）"),
            mapOf("metric" to "主仓 / 分仓", "platform" to "唯品会", "definition" to "按货号(msn)前缀最长匹配 warehouse_prefix_config 的仓库组；主仓是内置组，具体归入主仓的款由主仓前缀配置决定；未匹配归「未配置」"),
            mapOf("metric" to "爱库存取消 vs 售后退款", "platform" to "爱库存", "definition" to "订单 status=3 或商品行 sku_order_status 6/7 且取消原因不含「退」=取消，不计销售额；取消原因含「退」=售后退款，销售额照常计入，退款金额单独统计"),
            mapOf("metric" to "爱库存订单状态", "platform" to "爱库存", "definition" to "1 待发货、2 已发货、3 已取消、6 售后退款（由售后退款行重新归类）、21 部分发货"),
            mapOf("metric" to "时间口径", "platform" to "全平台", "definition" to "唯品会/天猫/拼多多按统计日期 stat_date；爱库存按下单时间 order_create_time（区间左闭右开）")
        )
    }
}
