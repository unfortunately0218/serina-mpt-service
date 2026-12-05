package com.soofashion.mpts.module.ecommerce.service

import com.soofashion.mpts.module.ecommerce.dao.PlatformTimelineMapper
import com.soofashion.mpts.module.ecommerce.dto.PlatformDailyRow
import com.soofashion.mpts.module.ecommerce.dto.PlatformDateRange
import com.soofashion.mpts.module.ecommerce.dto.PlatformTimelineOption
import com.soofashion.mpts.module.ecommerce.dto.PlatformTimelinePoint
import com.soofashion.mpts.module.ecommerce.dto.PlatformTimelineResponse
import com.soofashion.mpts.module.ecommerce.dto.PlatformTimelineSeries
import com.soofashion.mpts.module.ecommerce.dto.PlatformWarehouseRule
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * 平台销售对比时间轴：唯品会 / 天猫 / 拼多多 / 爱库存按同一维度逐日对比。
 *
 * 可加指标：曝光UV、商详UV、销售额、销售量、客户数；
 * 购买转化率按平台口径计算（客户数 / 商详UV）。
 * 唯品会展示「主仓（含线下款）」与「全品牌」两个维度，天猫按店铺拆分，其余平台各一条。
 */
@Service
class PlatformTimelineService(
    private val mapper: PlatformTimelineMapper,
    private val vipExternalSalesService: VipExternalSalesService
) {

    companion object {
        const val PLATFORM_VIP = "vip"
        const val PLATFORM_TMALL = "tmall"
        const val PLATFORM_PDD = "pdd"
        const val PLATFORM_AIKUCUN = "aikucun"

        const val VIP_MAIN = "main"
        const val VIP_ALL = "all"

        private val PLATFORM_ORDER =
            listOf(PLATFORM_VIP, PLATFORM_TMALL, PLATFORM_PDD, PLATFORM_AIKUCUN)
        private const val DEFAULT_DAYS = 14
        private const val MAX_RANGE_DAYS = 3700
        private const val DATE_INDEX_MAX_DAYS = 31
        private const val MAIN_WAREHOUSE = "主仓"
        private const val SHOP_SEPARATOR = "|"
    }

    data class Range(val days: Int, val start: LocalDate, val end: LocalDate)

    /** 当前 / 去年同期两份原始数据 */
    private data class LoadedData(
        val vipMain: Map<LocalDate, PlatformDailyRow> = emptyMap(),
        val vipAll: Map<LocalDate, PlatformDailyRow> = emptyMap(),
        val tmall: Map<String, Map<LocalDate, PlatformDailyRow>> = emptyMap(),
        val pdd: Map<LocalDate, PlatformDailyRow> = emptyMap(),
        val aikucun: Map<LocalDate, PlatformDailyRow> = emptyMap()
    )

    private data class SeriesRef(val key: String, val platform: String, val shop: String)

    fun timeline(
        days: Int?,
        startDate: LocalDate?,
        endDate: LocalDate?,
        platforms: List<String>?,
        shops: List<String>?
    ): PlatformTimelineResponse {
        val selectedPlatforms = normalizePlatforms(platforms)
        val allOptions = buildOptions()
        val shopKeys = shops.orEmpty()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

        val refs = buildSeriesRefs(selectedPlatforms, shopKeys)
        val range = resolveRange(days, startDate, endDate, selectedPlatforms)
            ?: return PlatformTimelineResponse(options = allOptions)
        val useDateIndex = range.days <= DATE_INDEX_MAX_DAYS
        val current = load(range.start, range.end, useDateIndex, refs)
        val lastYear = load(range.start.minusYears(1), range.end.minusYears(1), useDateIndex, refs)
        val dates = generateSequence(range.start) { it.plusDays(1) }.take(range.days).toList()

        val series = refs.map { ref ->
            PlatformTimelineSeries(
                key = ref.key,
                platform = ref.platform,
                shop = ref.shop,
                current = dates.map { date ->
                    pointOf(date, dataOf(current, ref, date))
                },
                lastYear = dates.map { date ->
                    val lastDate = date.minusYears(1)
                    pointOf(lastDate, dataOf(lastYear, ref, lastDate))
                }
            )
        }

        return PlatformTimelineResponse(
            startDate = range.start,
            endDate = range.end,
            lastYearStartDate = range.start.minusYears(1),
            lastYearEndDate = range.end.minusYears(1),
            earliestDate = earliestOf(selectedPlatforms),
            days = range.days,
            dates = dates,
            options = allOptions,
            series = series
        )
    }

    private fun normalizePlatforms(platforms: List<String>?): List<String> {
        val requested = platforms.orEmpty()
            .map { it.trim().lowercase() }
            .filter { it in PLATFORM_ORDER }
            .distinct()
        return if (requested.isEmpty()) PLATFORM_ORDER else PLATFORM_ORDER.filter { it in requested }
    }

    private fun buildOptions(): List<PlatformTimelineOption> {
        val options = mutableListOf<PlatformTimelineOption>()
        options += PlatformTimelineOption(seriesKey(PLATFORM_VIP, VIP_MAIN), PLATFORM_VIP, VIP_MAIN)
        options += PlatformTimelineOption(seriesKey(PLATFORM_VIP, VIP_ALL), PLATFORM_VIP, VIP_ALL)
        mapper.selectTmallStores().forEach { store ->
            options += PlatformTimelineOption(seriesKey(PLATFORM_TMALL, store), PLATFORM_TMALL, store)
        }
        options += PlatformTimelineOption(PLATFORM_PDD, PLATFORM_PDD, "")
        options += PlatformTimelineOption(PLATFORM_AIKUCUN, PLATFORM_AIKUCUN, "")
        return options
    }

    private fun buildSeriesRefs(
        platforms: List<String>,
        shopKeys: Set<String>
    ): List<SeriesRef> {
        val refs = mutableListOf<SeriesRef>()
        if (PLATFORM_VIP in platforms) {
            listOf(VIP_MAIN, VIP_ALL).forEach { scope ->
                val key = seriesKey(PLATFORM_VIP, scope)
                if (shopKeys.isEmpty() || key in shopKeys) {
                    refs += SeriesRef(key, PLATFORM_VIP, scope)
                }
            }
        }
        if (PLATFORM_TMALL in platforms) {
            mapper.selectTmallStores().forEach { store ->
                val key = seriesKey(PLATFORM_TMALL, store)
                if (shopKeys.isEmpty() || key in shopKeys) {
                    refs += SeriesRef(key, PLATFORM_TMALL, store)
                }
            }
        }
        if (PLATFORM_PDD in platforms) {
            refs += SeriesRef(PLATFORM_PDD, PLATFORM_PDD, "")
        }
        if (PLATFORM_AIKUCUN in platforms) {
            refs += SeriesRef(PLATFORM_AIKUCUN, PLATFORM_AIKUCUN, "")
        }
        return refs
    }

    private fun seriesKey(platform: String, shop: String): String =
        if (shop.isEmpty()) platform else "$platform$SHOP_SEPARATOR$shop"

    private fun load(
        start: LocalDate,
        end: LocalDate,
        useDateIndex: Boolean,
        refs: List<SeriesRef>
    ): LoadedData {
        if (start.isAfter(end)) return LoadedData()
        val platforms = refs.map { it.platform }.toSet()
        val rules = if (PLATFORM_VIP in platforms) mapper.selectWarehouseRules() else emptyList()

        val hasVipMain = refs.any { it.platform == PLATFORM_VIP && it.shop == VIP_MAIN }
        val hasVipAll = refs.any { it.platform == PLATFORM_VIP && it.shop == VIP_ALL }
        // 站外销售并入唯品主仓：主仓维度与全品牌维度都包含站外，不再单列站外曲线
        val vipExternal = if (hasVipMain || hasVipAll) {
            loadVipExternal(start, end)
        } else {
            emptyMap()
        }
        val vipMain = if (hasVipMain) {
            mergeVipRows(loadVip(start, end, useDateIndex, rules, mainOnly = true), vipExternal)
        } else {
            emptyMap()
        }
        val vipAllRaw = if (hasVipAll) {
            loadVip(start, end, useDateIndex, rules, mainOnly = false)
        } else {
            emptyMap()
        }
        // 唯品会「全品牌」包含站外渠道
        val vipAll = mergeVipRows(vipAllRaw, vipExternal)
        val tmallStores = refs.filter { it.platform == PLATFORM_TMALL }.map { it.shop }
        val tmall = if (tmallStores.isNotEmpty()) {
            mapper.selectTmallDaily(start, end, tmallStores)
                .mapNotNull { row ->
                    val date = row.statDate ?: return@mapNotNull null
                    row.shop to (date to row)
                }
                .groupBy({ it.first }, { it.second })
                .mapValues { (_, items) -> items.toMap() }
        } else {
            emptyMap()
        }
        val pdd = if (PLATFORM_PDD in platforms) {
            mapper.selectPddDaily(start, end).mapNotNull { row ->
                row.statDate?.let { it to row }
            }.toMap()
        } else {
            emptyMap()
        }
        val aikucun = if (PLATFORM_AIKUCUN in platforms) {
            mapper.selectAikucunDaily(start.atStartOfDay(), end.plusDays(1).atStartOfDay())
                .mapNotNull { row ->
                    row.statDate?.let { it to row }
                }.toMap()
        } else {
            emptyMap()
        }
        return LoadedData(vipMain, vipAll, tmall, pdd, aikucun)
    }

    /** 站外渠道按天汇总（无曝光/商详口径，转化率展示为 0） */
    private fun loadVipExternal(start: LocalDate, end: LocalDate): Map<LocalDate, PlatformDailyRow> =
        vipExternalSalesService.dailyTotals(start, end).mapNotNull { row ->
            row.statDate?.let { date ->
                date to PlatformDailyRow(
                    statDate = date,
                    shop = VIP_MAIN,
                    salesAmount = row.salesAmount,
                    salesQty = row.salesQty,
                    customerCount = row.customerCount
                )
            }
        }.toMap()

    private fun mergeVipRows(
        base: Map<LocalDate, PlatformDailyRow>,
        extra: Map<LocalDate, PlatformDailyRow>
    ): Map<LocalDate, PlatformDailyRow> {
        if (extra.isEmpty()) return base
        val dates = (base.keys + extra.keys).toSet()
        return dates.associateWith { date ->
            val a = base[date]
            val b = extra[date]
            PlatformDailyRow(
                statDate = date,
                shop = VIP_ALL,
                exposureUv = (a?.exposureUv ?: 0) + (b?.exposureUv ?: 0),
                detailUv = (a?.detailUv ?: 0) + (b?.detailUv ?: 0),
                salesAmount = (a?.salesAmount ?: BigDecimal.ZERO) + (b?.salesAmount ?: BigDecimal.ZERO),
                salesQty = (a?.salesQty ?: 0) + (b?.salesQty ?: 0),
                customerCount = (a?.customerCount ?: 0) + (b?.customerCount ?: 0)
            )
        }
    }

    private fun loadVip(
        start: LocalDate,
        end: LocalDate,
        useDateIndex: Boolean,
        rules: List<PlatformWarehouseRule>,
        mainOnly: Boolean
    ): Map<LocalDate, PlatformDailyRow> {
        // 主仓维度依赖前缀规则；未配置任何前缀时主仓无数据
        if (mainOnly && rules.isEmpty()) return emptyMap()
        return mapper.selectVipDaily(
            startDate = start,
            endDate = end,
            useDateIndex = useDateIndex,
            rules = rules,
            mainOnly = mainOnly,
            mainPrefix = MAIN_WAREHOUSE,
            shop = if (mainOnly) VIP_MAIN else VIP_ALL
        ).mapNotNull { row ->
            row.statDate?.let { it to row }
        }.toMap()
    }

    private fun dataOf(data: LoadedData, ref: SeriesRef, date: LocalDate): PlatformDailyRow? =
        when (ref.platform) {
            PLATFORM_VIP ->
                when (ref.shop) {
                    VIP_MAIN -> data.vipMain[date]
                    else -> data.vipAll[date]
                }
            PLATFORM_TMALL -> data.tmall[ref.shop]?.get(date)
            PLATFORM_PDD -> data.pdd[date]
            PLATFORM_AIKUCUN -> data.aikucun[date]
            else -> null
        }

    private fun pointOf(date: LocalDate, row: PlatformDailyRow?): PlatformTimelinePoint {
        val detailUv = row?.detailUv ?: 0
        val customerCount = row?.customerCount ?: 0
        return PlatformTimelinePoint(
            statDate = date,
            exposureUv = row?.exposureUv ?: 0,
            detailUv = detailUv,
            salesAmount = row?.salesAmount ?: BigDecimal.ZERO,
            salesQty = row?.salesQty ?: 0,
            customerCount = customerCount,
            conversionRate = if (detailUv <= 0) {
                BigDecimal.ZERO
            } else {
                BigDecimal(customerCount)
                    .multiply(BigDecimal(100))
                    .divide(BigDecimal(detailUv), 2, RoundingMode.HALF_UP)
            }
        )
    }

    private fun resolveRange(
        days: Int?,
        startDate: LocalDate?,
        endDate: LocalDate?,
        platforms: List<String>
    ): Range? {
        if (startDate != null || endDate != null) {
            val start = startDate
                ?: throw IllegalArgumentException("自定义区间需同时提供开始日期和结束日期")
            val end = endDate
                ?: throw IllegalArgumentException("自定义区间需同时提供开始日期和结束日期")
            require(!start.isAfter(end)) { "开始日期不能晚于结束日期" }
            val span = (ChronoUnit.DAYS.between(start, end) + 1).toInt()
            require(span <= MAX_RANGE_DAYS) { "日期区间不能超过 $MAX_RANGE_DAYS 天" }
            return Range(span, start, end)
        }
        val latest = platforms.mapNotNull { platform ->
            dateRangeOf(platform).latest
        }.maxOrNull() ?: return null
        val span = (days ?: DEFAULT_DAYS).coerceIn(1, MAX_RANGE_DAYS)
        return Range(span, latest.minusDays((span - 1).toLong()), latest)
    }

    private fun earliestOf(platforms: List<String>): LocalDate? =
        platforms.mapNotNull { platform -> dateRangeOf(platform).earliest }.minOrNull()

    private fun dateRangeOf(platform: String): PlatformDateRange = when (platform) {
        PLATFORM_VIP -> {
            val internal = mapper.selectVipDateRange()
            val externalEarliest = vipExternalSalesService.earliestDate()
            val externalLatest = vipExternalSalesService.latestDate()
            PlatformDateRange(
                earliest = listOfNotNull(internal.earliest, externalEarliest).minOrNull(),
                latest = listOfNotNull(internal.latest, externalLatest).maxOrNull()
            )
        }
        PLATFORM_TMALL -> mapper.selectTmallDateRange()
        PLATFORM_PDD -> mapper.selectPddDateRange()
        PLATFORM_AIKUCUN -> mapper.selectAikucunDateRange()
        else -> PlatformDateRange()
    }
}
