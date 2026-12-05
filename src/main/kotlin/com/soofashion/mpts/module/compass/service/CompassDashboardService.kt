package com.soofashion.mpts.module.compass.service

import com.soofashion.mpts.module.compass.dao.CompassSkuSalesMapper
import com.soofashion.mpts.module.compass.dto.CompassDashboardBreakdownItem
import com.soofashion.mpts.module.compass.dto.CompassDashboardBreakdownRow
import com.soofashion.mpts.module.compass.dto.CompassDashboardDailyRow
import com.soofashion.mpts.module.compass.dto.CompassDashboardOverview
import com.soofashion.mpts.module.compass.dto.CompassDashboardTrendPoint
import com.soofashion.mpts.module.compass.dto.CompassDashboardWarehouse
import com.soofashion.mpts.module.compass.dto.WarehousePrefixRule
import com.soofashion.mpts.module.ecommerce.service.VipExternalSalesService
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/**
 * 首页罗盘看板：按款号前缀分仓配置聚合最新销售数据。
 *
 * 主仓口径：仓库名以「主仓」开头的配置（主仓、主仓（线下款））合并为「罗盘主仓」，
 * 其余仓库作为分仓展示；前缀按最长匹配优先。
 */
@Service
class CompassDashboardService(
    private val compassMapper: CompassSkuSalesMapper,
    private val warehousePrefixService: WarehousePrefixConfigService,
    private val vipExternalSalesService: VipExternalSalesService
) {

    companion object {
        private const val MAIN_GROUP = "唯品会主仓"
        private const val UNCONFIGURED = "未配置"
        private const val CATEGORY_LIMIT = 8
        private val PRICE_BAND_ORDER = listOf(
            "0-99", "100-199", "200-299", "300-499", "500-799", "800-999", "1000+"
        )
    }

    fun overview(days: Int): CompassDashboardOverview {
        val range = days.coerceIn(7, 60)
        val compassDates = compassMapper.selectRecentStatDates(range).sorted()
        // 站外明细可能与罗盘导入日期不完全重合，取两边日期并集，避免站外数据被漏掉
        val externalDates = vipExternalSalesService.recentStatDates(range).sorted()
        val dates = (compassDates + externalDates).distinct().sorted().takeLast(range)
        if (dates.isEmpty()) {
            return CompassDashboardOverview(days = range)
        }
        val latest = compassDates.lastOrNull() ?: dates.last()
        val prevDate = dates.lastOrNull { it.isBefore(latest) }
        val configs = warehousePrefixService.listAll()
            .map { it.prefix.trim() to it.warehouseName.trim() }
            .filter { it.first.isNotEmpty() && it.second.isNotEmpty() }
            .distinct()
            .sortedByDescending { it.first.length }
        val rules = configs
            .map { (prefix, warehouseName) -> WarehousePrefixRule(prefix, groupNameOf(warehouseName)) }
            .ifEmpty { listOf(WarehousePrefixRule("", UNCONFIGURED)) }

        val rows = compassMapper.selectDashboardDailyRows(
            dates.first(),
            latest,
            rules,
            useDateIndex = range <= 30
        )
        val externalRows = vipExternalSalesService.dailyTotals(dates.first(), latest)
            .filter { it.statDate != null && !it.statDate!!.isAfter(latest) }
            .mapNotNull { row ->
                val statDate = row.statDate ?: return@mapNotNull null
                CompassDashboardDailyRow(
                    statDate = statDate,
                    warehouseName = VipExternalSalesService.WAREHOUSE_NAME,
                    salesQty = row.salesQty,
                    salesAmount = row.salesAmount,
                    activeMsns = row.activeMsns
                )
            }
        // 站外销售并入主仓后，同一天同一仓库会出现两行，先合并再进入分组，避免按日期去重时丢数据
        val allRows = mutableMapOf<Pair<java.time.LocalDate, String>, CompassDashboardDailyRow>()
        (rows + externalRows).forEach { row ->
            val date = row.statDate ?: return@forEach
            val key = date to row.warehouseName
            val existing = allRows[key]
            if (existing == null) {
                allRows[key] = row
            } else {
                existing.salesQty += row.salesQty
                existing.salesAmount = existing.salesAmount + row.salesAmount
                existing.exposureUv += row.exposureUv
                existing.detailUv += row.detailUv
                existing.favoriteCount += row.favoriteCount
                existing.cartUv += row.cartUv
                existing.activeMsns += row.activeMsns
                existing.activeStyles += row.activeStyles
            }
        }
        val mergedRows = allRows.values.toList()
        val mainCategories = buildBreakdown(
            compassMapper.selectMainCategoryRows(latest, rules, MAIN_GROUP),
            limit = CATEGORY_LIMIT
        )
        val mainPriceBands = buildBreakdown(
            compassMapper.selectMainPriceBandRows(latest, rules, MAIN_GROUP),
            order = PRICE_BAND_ORDER
        )
        val namesByGroup = configs.groupBy({ groupNameOf(it.second) }, { it.second })
        val totalAmount = mergedRows.filter { it.statDate == latest }
            .fold(BigDecimal.ZERO) { acc, row -> acc + row.salesAmount }

        val summaries = mergedRows.groupBy { it.warehouseName }.map { (group, groupRows) ->
            buildWarehouse(
                groupName = group,
                names = namesByGroup[group].orEmpty(),
                dates = dates,
                rowsByDate = groupRows.associateBy { it.statDate },
                latest = latest,
                prevDate = prevDate,
                totalAmount = totalAmount
            )
        }.associateBy { it.name }

        val main = summaries[MAIN_GROUP]
        val branches = summaries.values
            .filter { it.name != MAIN_GROUP }
            .filter { it.salesQty > 0 || it.salesAmount > BigDecimal.ZERO || it.exposureUv > 0 }
            .sortedByDescending { it.salesAmount }

        return CompassDashboardOverview(
            statDate = latest,
            prevDate = prevDate,
            importedAt = rows.maxOfOrNull { it.latestImportedAt ?: java.time.LocalDateTime.MIN }
                ?.takeIf { it != java.time.LocalDateTime.MIN }
                ?: vipExternalSalesService.maxImportedAt() ?: compassMapper.selectMaxImportedAt(),
            days = range,
            main = main,
            branches = branches,
            total = buildTotal(dates, prevDate, mergedRows, totalAmount),
            mainCategories = mainCategories,
            mainPriceBands = mainPriceBands
        )
    }

    private fun buildWarehouse(
        groupName: String,
        names: List<String>,
        dates: List<LocalDate>,
        rowsByDate: Map<LocalDate?, CompassDashboardDailyRow>,
        latest: LocalDate,
        prevDate: LocalDate?,
        totalAmount: BigDecimal
    ): CompassDashboardWarehouse {
        val latestRow = rowsByDate[latest]
        val prevRow = prevDate?.let { rowsByDate[it] }
        val trend = dates.map { date ->
            rowsByDate[date]?.toTrendPoint(date) ?: CompassDashboardTrendPoint(date)
        }
        return CompassDashboardWarehouse(
            name = groupName,
            warehouseNames = names.distinct().ifEmpty { listOf(groupName) },
            salesQty = latestRow?.salesQty ?: 0,
            salesAmount = latestRow?.salesAmount ?: BigDecimal.ZERO,
            exposureUv = latestRow?.exposureUv ?: 0,
            detailUv = latestRow?.detailUv ?: 0,
            favoriteCount = latestRow?.favoriteCount ?: 0,
            cartUv = latestRow?.cartUv ?: 0,
            activeStyles = latestRow?.activeStyles ?: 0,
            activeMsns = latestRow?.activeMsns ?: 0,
            clickRate = percent(latestRow?.detailUv ?: 0, latestRow?.exposureUv ?: 0),
            salesAmountChange = change(latestRow?.salesAmount ?: BigDecimal.ZERO, prevRow?.salesAmount),
            salesQtyChange = change(
                BigDecimal.valueOf(latestRow?.salesQty ?: 0),
                prevRow?.salesQty?.let { BigDecimal.valueOf(it) }
            ),
            salesAmountShare = share(latestRow?.salesAmount ?: BigDecimal.ZERO, totalAmount),
            trend = trend
        )
    }

    private fun buildTotal(
        dates: List<LocalDate>,
        prevDate: LocalDate?,
        rows: List<CompassDashboardDailyRow>,
        totalAmount: BigDecimal
    ): CompassDashboardWarehouse {
        val latest = aggregate(rows.filter { it.statDate == dates.last() })
        val prev = aggregate(rows.filter { it.statDate == prevDate })
        val trend = dates.map { date ->
            val agg = aggregate(rows.filter { it.statDate == date })
            CompassDashboardTrendPoint(
                statDate = date,
                salesQty = agg.salesQty,
                salesAmount = agg.salesAmount,
                exposureUv = agg.exposureUv,
                detailUv = agg.detailUv
            )
        }
        return CompassDashboardWarehouse(
            name = "全仓合计",
            salesQty = latest.salesQty,
            salesAmount = latest.salesAmount,
            exposureUv = latest.exposureUv,
            detailUv = latest.detailUv,
            favoriteCount = latest.favoriteCount,
            cartUv = latest.cartUv,
            activeStyles = latest.activeStyles,
            activeMsns = latest.activeMsns,
            clickRate = percent(latest.detailUv, latest.exposureUv),
            salesAmountChange = change(latest.salesAmount, prev.salesAmount.takeIf { prevDate != null }),
            salesQtyChange = change(latest.salesQty.toBigDecimal(), prev.salesQty.toBigDecimal().takeIf { prevDate != null }),
            salesAmountShare = if (totalAmount > BigDecimal.ZERO) BigDecimal("100.0") else BigDecimal.ZERO,
            trend = trend
        )
    }

    private fun buildBreakdown(
        rows: List<CompassDashboardBreakdownRow>,
        limit: Int? = null,
        order: List<String>? = null
    ): List<CompassDashboardBreakdownItem> {
        val valid = rows.filter { it.salesQty > 0 || it.salesAmount > BigDecimal.ZERO }
        val arranged = when {
            // 固定档位（价格段）保留全部区间，无数据的补 0 展示
            order != null -> order.map { name ->
                valid.firstOrNull { it.name == name } ?: CompassDashboardBreakdownRow(name = name)
            }
            limit != null && valid.size > limit -> {
                val sorted = valid.sortedByDescending { it.salesAmount }
                val head = sorted.take(limit - 1)
                val rest = sorted.drop(limit - 1)
                head + CompassDashboardBreakdownRow(
                    name = "其他",
                    salesQty = rest.sumOf { it.salesQty },
                    salesAmount = rest.fold(BigDecimal.ZERO) { acc, row -> acc + row.salesAmount }
                )
            }
            else -> valid.sortedByDescending { it.salesAmount }
        }
        val totalQty = arranged.sumOf { it.salesQty }
        val totalAmount = arranged.fold(BigDecimal.ZERO) { acc, row -> acc + row.salesAmount }
        return arranged.map { row ->
            CompassDashboardBreakdownItem(
                name = row.name,
                salesQty = row.salesQty,
                salesAmount = row.salesAmount,
                avgPrice = if (row.salesQty > 0) {
                    row.salesAmount.divide(BigDecimal.valueOf(row.salesQty), 2, RoundingMode.HALF_UP)
                } else {
                    BigDecimal.ZERO
                },
                salesQtyShare = share(row.salesQty.toBigDecimal(), totalQty.toBigDecimal()),
                salesAmountShare = share(row.salesAmount, totalAmount)
            )
        }
    }

    private data class Aggregate(
        val salesQty: Long = 0,
        val salesAmount: BigDecimal = BigDecimal.ZERO,
        val exposureUv: Long = 0,
        val detailUv: Long = 0,
        val favoriteCount: Long = 0,
        val cartUv: Long = 0,
        val activeStyles: Int = 0,
        val activeMsns: Int = 0
    )

    private fun aggregate(rows: List<CompassDashboardDailyRow>): Aggregate {
        var salesQty = 0L
        var salesAmount = BigDecimal.ZERO
        var exposureUv = 0L
        var detailUv = 0L
        var favoriteCount = 0L
        var cartUv = 0L
        var activeStyles = 0
        var activeMsns = 0
        rows.forEach { row ->
            salesQty += row.salesQty
            salesAmount += row.salesAmount
            exposureUv += row.exposureUv
            detailUv += row.detailUv
            favoriteCount += row.favoriteCount
            cartUv += row.cartUv
            activeStyles += row.activeStyles
            activeMsns += row.activeMsns
        }
        return Aggregate(
            salesQty = salesQty,
            salesAmount = salesAmount,
            exposureUv = exposureUv,
            detailUv = detailUv,
            favoriteCount = favoriteCount,
            cartUv = cartUv,
            activeStyles = activeStyles,
            activeMsns = activeMsns
        )
    }

    private fun CompassDashboardDailyRow.toTrendPoint(date: LocalDate) = CompassDashboardTrendPoint(
        statDate = date,
        salesQty = salesQty,
        salesAmount = salesAmount,
        exposureUv = exposureUv,
        detailUv = detailUv
    )

    private fun groupNameOf(warehouseName: String): String =
        if (warehouseName.startsWith("主仓")) MAIN_GROUP else warehouseName

    private fun percent(numerator: Long, denominator: Long): BigDecimal =
        if (denominator <= 0) {
            BigDecimal.ZERO
        } else {
            BigDecimal.valueOf(numerator).multiply(BigDecimal("100"))
                .divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP)
        }

    private fun share(amount: BigDecimal, total: BigDecimal): BigDecimal =
        if (total <= BigDecimal.ZERO) {
            BigDecimal.ZERO
        } else {
            amount.multiply(BigDecimal("100")).divide(total, 1, RoundingMode.HALF_UP)
        }

    private fun change(current: BigDecimal, previous: BigDecimal?): BigDecimal? {
        if (previous == null || previous.compareTo(BigDecimal.ZERO) == 0) return null
        return current.subtract(previous).multiply(BigDecimal("100"))
            .divide(previous, 1, RoundingMode.HALF_UP)
    }
}
