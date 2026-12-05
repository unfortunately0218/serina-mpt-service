package com.soofashion.mpts.module.ecommerce.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.compass.dao.CompassSummaryMapper
import com.soofashion.mpts.module.compass.service.CompassSummaryService
import com.soofashion.mpts.module.ecommerce.dao.EcommerceShopDailyMapper
import com.soofashion.mpts.module.ecommerce.dao.EcommerceShopTargetMapper
import com.soofashion.mpts.module.ecommerce.dao.EcommerceShopYearTargetMapper
import com.soofashion.mpts.module.ecommerce.dao.PlatformTimelineMapper
import com.soofashion.mpts.module.ecommerce.dto.EcommerceDailyReportGroup
import com.soofashion.mpts.module.ecommerce.dto.EcommerceDailyReportResponse
import com.soofashion.mpts.module.ecommerce.dto.EcommerceDailyReportShop
import com.soofashion.mpts.module.ecommerce.dto.EcommerceDailyReportTotal
import com.soofashion.mpts.module.ecommerce.dto.EcommerceShopOption
import com.soofashion.mpts.module.ecommerce.entity.EcommerceShopDailyEntity
import com.soofashion.mpts.module.ecommerce.entity.EcommerceShopTargetEntity
import com.soofashion.mpts.module.ecommerce.entity.EcommerceShopYearTargetEntity
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/**
 * 电商日报表：自营 = 唯品主仓（含线下款）+ 全部内置店铺 + 全部自定义店铺；
 * 合作 = 唯品会除主仓外的分仓。店铺日销导入值按天覆盖平台数据。
 */
@Service
class EcommerceDailyReportService(
    private val shopService: EcommerceShopService,
    private val timelineMapper: PlatformTimelineMapper,
    private val dailyMapper: EcommerceShopDailyMapper,
    private val monthTargetMapper: EcommerceShopTargetMapper,
    private val yearTargetMapper: EcommerceShopYearTargetMapper,
    private val summaryMapper: CompassSummaryMapper,
    private val summaryService: CompassSummaryService,
    private val vipExternalSalesService: VipExternalSalesService
) {

    companion object {
        const val GROUP_SELF = "self"
        const val GROUP_PARTNER = "partner"
        private const val GROUP_SELF_NAME = "自营"
        private const val GROUP_PARTNER_NAME = "合作"
        private val MONTH_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM")
        private val ZERO: BigDecimal = BigDecimal.ZERO
        private const val HUNDRED = 100
    }

    fun report(date: LocalDate): EcommerceDailyReportResponse {
        val yearStart = date.withDayOfYear(1)
        val monthStart = date.withDayOfMonth(1)
        val monthKey = YearMonth.from(date).format(MONTH_FORMAT)
        val lastWeek = date.minusDays(7)
        val lastYear = date.minusYears(1)

        val shops = shopService.list()
        if (shops.isEmpty()) {
            return EcommerceDailyReportResponse(
                reportDate = date,
                lastWeekDate = lastWeek,
                lastYearDate = lastYear,
                monthEnd = YearMonth.from(date).atEndOfMonth(),
                monthProgress = monthProgress(date),
                yearProgress = yearProgress(date),
                total = emptyTotal()
            )
        }

        val mainKey = shopService.vipMainShopKey()
        val vipByGroup = loadVipByGroup(yearStart, date, lastWeek, lastYear)
        val vipExternalByDate = loadVipExternalByDate(yearStart, date, lastWeek, lastYear)
        val vipMainByDate = vipByGroup
            .filterKeys { it.startsWith(EcommerceShopService.MAIN_WAREHOUSE) }
            .values
            .flatMap { it.entries }
            .groupBy({ it.key }, { it.value })
            .mapValues { (_, values) -> values.fold(ZERO, BigDecimal::add) }
            .toMutableMap()
            .apply {
                // 站外销售并入唯品主仓，电商日报不再单列「站外」店铺
                vipExternalByDate.forEach { (day, amount) ->
                    this[day] = (this[day] ?: ZERO) + amount
                }
            }
        val tmallByShop = loadTmallByShop(yearStart, date, lastWeek, lastYear)
        val pddByDate = loadPddByDate(yearStart, date, lastWeek, lastYear)
        val aikucunByDate = loadAikucunByDate(yearStart, date, lastWeek, lastYear)
        val importedByShop = loadImportedByShop(yearStart, date, lastWeek, lastYear)
        val monthTargets = monthTargetMapper.selectList(
            QueryWrapper<EcommerceShopTargetEntity>().eq("target_month", monthKey)
        ).associateBy { it.shopKey }
        val yearTargets = yearTargetMapper.selectList(
            QueryWrapper<EcommerceShopYearTargetEntity>().eq("target_year", date.year)
        ).associateBy { it.shopKey }

        val rows = shops.map { shop ->
            val base = when {
                !shop.builtin -> emptyMap()
                shop.platform == EcommerceShopService.PLATFORM_VIP && shop.shopKey == mainKey -> vipMainByDate
                shop.platform == EcommerceShopService.PLATFORM_VIP -> vipByGroup[shop.shopName].orEmpty()
                shop.platform == EcommerceShopService.PLATFORM_TMALL -> tmallByShop[shop.shopName].orEmpty()
                shop.platform == EcommerceShopService.PLATFORM_PDD -> pddByDate
                shop.platform == EcommerceShopService.PLATFORM_AIKUCUN -> aikucunByDate
                else -> emptyMap()
            }
            val series = base.toMutableMap()
            // 自定义店铺的日销只来自 ecommerce_shop_daily；内置店铺以平台数据为准
            if (!shop.builtin) {
                importedByShop[shop.shopKey]?.forEach { (day, amount) -> series[day] = amount }
            }

            val daySales = series[date] ?: ZERO
            val monthSales = sumRange(series, monthStart, date)
            val yearSales = sumRange(series, yearStart, date)
            val lastWeekSales = series[lastWeek] ?: ZERO
            val lastYearSales = series[lastYear] ?: ZERO

            val monthTarget = monthTargets[shop.shopKey]?.targetAmount
            // 年度目标取「店铺年度目标」当年设置值，不做月度累加
            val yearTarget = yearTargets[shop.shopKey]?.targetAmount

            EcommerceDailyReportShop(
                shopKey = shop.shopKey,
                platform = shop.platform,
                shopName = shop.shopName,
                shopCode = shop.shopCode,
                editable = shop.platform != EcommerceShopService.PLATFORM_VIP &&
                    shop.platform != EcommerceShopService.PLATFORM_AIKUCUN &&
                    (!shop.builtin ||
                        shop.platform == EcommerceShopService.PLATFORM_TMALL ||
                        shop.platform == EcommerceShopService.PLATFORM_PDD),
                daySales = daySales,
                monthSales = monthSales,
                yearSales = yearSales,
                monthTarget = monthTarget,
                monthRate = percentOf(monthSales, monthTarget),
                yearTarget = yearTarget,
                yearRate = percentOf(yearSales, yearTarget),
                lastWeekSales = lastWeekSales,
                lastWeekRate = changeRate(daySales, lastWeekSales),
                lastYearSales = lastYearSales,
                lastYearRate = changeRate(daySales, lastYearSales)
            )
        }

        val partnerRows = shops.zip(rows)
            .filter { (shop, _) -> isPartner(shop, mainKey) }
            .map { (_, row) -> row }
        val selfRows = shops.zip(rows)
            .filter { (shop, _) -> !isPartner(shop, mainKey) }
            .map { (_, row) -> row }

        val groups = listOf(
            buildGroup(GROUP_SELF, GROUP_SELF_NAME, selfRows),
            buildGroup(GROUP_PARTNER, GROUP_PARTNER_NAME, partnerRows)
        ).filter { it.shops.isNotEmpty() }

        return EcommerceDailyReportResponse(
            reportDate = date,
            lastWeekDate = lastWeek,
            lastYearDate = lastYear,
            monthEnd = YearMonth.from(date).atEndOfMonth(),
            monthProgress = monthProgress(date),
            yearProgress = yearProgress(date),
            groups = groups,
            total = buildTotal(rows)
        )
    }

    /** 合作：唯品会内置分仓（主仓除外） */
    private fun isPartner(shop: EcommerceShopOption, mainKey: String): Boolean =
        shop.builtin &&
            shop.platform == EcommerceShopService.PLATFORM_VIP &&
            shop.shopKey != mainKey

    /** 唯品会站外销售：独立明细表按天汇总，并计入唯品主仓 */
    private fun loadVipExternalByDate(
        yearStart: LocalDate,
        date: LocalDate,
        lastWeek: LocalDate,
        lastYear: LocalDate
    ): Map<LocalDate, BigDecimal> {
        fun query(from: LocalDate, to: LocalDate): Map<LocalDate, BigDecimal> =
            vipExternalSalesService.dailyTotals(from, to)
                .mapNotNull { row -> row.statDate?.let { it to row.salesAmount } }
                .toMap()
        return query(yearStart, date) + query(lastWeek, lastWeek) + query(lastYear, lastYear)
    }

    private fun loadVipByGroup(
        yearStart: LocalDate,
        date: LocalDate,
        lastWeek: LocalDate,
        lastYear: LocalDate
    ): Map<String, Map<LocalDate, BigDecimal>> {
        // 优先读罗盘预聚合表：明细表按年扫描近百万行需 2 秒以上
        if (summaryService.isReady()) {
            val rows = summaryMapper.selectWarehouseDailyRows(lastYear, date, emptyList())
            return rows.groupBy { it.warehouse }.mapValues { (_, groupRows) ->
                groupRows.mapNotNull { row -> row.statDate?.let { it to row.salesAmount } }.toMap()
            }
        }
        val rules = timelineMapper.selectWarehouseRules()
        if (rules.isEmpty()) return emptyMap()
        val rows = timelineMapper.selectVipDailyByGroup(yearStart, date, rules) +
            timelineMapper.selectVipDailyByGroup(lastWeek, lastWeek, rules) +
            timelineMapper.selectVipDailyByGroup(lastYear, lastYear, rules)
        return rows.groupBy { it.groupName }.mapValues { (_, groupRows) ->
            groupRows.mapNotNull { row -> row.statDate?.let { it to row.salesAmount } }.toMap()
        }
    }

    private fun loadTmallByShop(
        yearStart: LocalDate,
        date: LocalDate,
        lastWeek: LocalDate,
        lastYear: LocalDate
    ): Map<String, Map<LocalDate, BigDecimal>> {
        val rows = timelineMapper.selectTmallDaily(yearStart, date, emptyList()) +
            timelineMapper.selectTmallDaily(lastWeek, lastWeek, emptyList()) +
            timelineMapper.selectTmallDaily(lastYear, lastYear, emptyList())
        return rows.groupBy { it.shop }.mapValues { (_, shopRows) ->
            shopRows.mapNotNull { row -> row.statDate?.let { it to row.salesAmount } }.toMap()
        }
    }

    private fun loadPddByDate(
        yearStart: LocalDate,
        date: LocalDate,
        lastWeek: LocalDate,
        lastYear: LocalDate
    ): Map<LocalDate, BigDecimal> =
        (timelineMapper.selectPddDaily(yearStart, date) +
            timelineMapper.selectPddDaily(lastWeek, lastWeek) +
            timelineMapper.selectPddDaily(lastYear, lastYear))
            .mapNotNull { row -> row.statDate?.let { it to row.salesAmount } }
            .toMap()

    /** 爱库存：日报表按下单时间汇总，包含取消单 */
    private fun loadAikucunByDate(
        yearStart: LocalDate,
        date: LocalDate,
        lastWeek: LocalDate,
        lastYear: LocalDate
    ): Map<LocalDate, BigDecimal> {
        fun query(from: LocalDate, to: LocalDate) = timelineMapper.selectAikucunDailyWithCancelled(
            from.atStartOfDay(),
            to.plusDays(1).atStartOfDay()
        )
        return (query(yearStart, date) + query(lastWeek, lastWeek) + query(lastYear, lastYear))
            .mapNotNull { row -> row.statDate?.let { it to row.salesAmount } }
            .toMap()
    }

    /** 店铺日销导入值：按店铺 + 日期覆盖平台数据 */
    private fun loadImportedByShop(
        yearStart: LocalDate,
        date: LocalDate,
        lastWeek: LocalDate,
        lastYear: LocalDate
    ): Map<String, Map<LocalDate, BigDecimal>> {
        val rows = dailyMapper.selectList(
            QueryWrapper<EcommerceShopDailyEntity>().and {
                it.between("stat_date", yearStart, date)
                    .or()
                    .eq("stat_date", lastWeek)
                    .or()
                    .eq("stat_date", lastYear)
            }
        )
        return rows.groupBy { it.shopKey }.mapValues { (_, shopRows) ->
            shopRows.mapNotNull { row ->
                row.statDate?.let { it to (row.salesAmount ?: ZERO) }
            }.toMap()
        }
    }

    private fun sumRange(series: Map<LocalDate, BigDecimal>, from: LocalDate, to: LocalDate): BigDecimal =
        series.entries
            .filter { !it.key.isBefore(from) && !it.key.isAfter(to) }
            .fold(ZERO) { acc, entry -> acc + entry.value }

    private fun buildGroup(key: String, name: String, rows: List<EcommerceDailyReportShop>): EcommerceDailyReportGroup =
        EcommerceDailyReportGroup(
            key = key,
            name = name,
            daySales = rows.fold(ZERO) { acc, row -> acc + row.daySales },
            monthSales = rows.fold(ZERO) { acc, row -> acc + row.monthSales },
            shops = rows
        )

    private fun buildTotal(rows: List<EcommerceDailyReportShop>): EcommerceDailyReportTotal {
        val daySales = rows.fold(ZERO) { acc, row -> acc + row.daySales }
        val monthSales = rows.fold(ZERO) { acc, row -> acc + row.monthSales }
        val yearSales = rows.fold(ZERO) { acc, row -> acc + row.yearSales }
        val lastWeekSales = rows.fold(ZERO) { acc, row -> acc + row.lastWeekSales }
        val lastYearSales = rows.fold(ZERO) { acc, row -> acc + row.lastYearSales }
        val monthTargets = rows.mapNotNull { it.monthTarget }
        val yearTargets = rows.mapNotNull { it.yearTarget }
        val monthTarget = monthTargets.takeIf { it.isNotEmpty() }?.fold(ZERO, BigDecimal::add)
        val yearTarget = yearTargets.takeIf { it.isNotEmpty() }?.fold(ZERO, BigDecimal::add)
        return EcommerceDailyReportTotal(
            daySales = daySales,
            monthSales = monthSales,
            yearSales = yearSales,
            monthTarget = monthTarget,
            monthRate = percentOf(monthSales, monthTarget),
            yearTarget = yearTarget,
            yearRate = percentOf(yearSales, yearTarget),
            lastWeekSales = lastWeekSales,
            lastWeekRate = changeRate(daySales, lastWeekSales),
            lastYearSales = lastYearSales,
            lastYearRate = changeRate(daySales, lastYearSales)
        )
    }

    private fun emptyTotal() = EcommerceDailyReportTotal(
        daySales = ZERO,
        monthSales = ZERO,
        yearSales = ZERO,
        lastWeekSales = ZERO,
        lastYearSales = ZERO
    )

    /** 完成率（%）：目标为空或为 0 时返回 null，前端显示「-」 */
    private fun percentOf(numerator: BigDecimal, denominator: BigDecimal?): BigDecimal? {
        if (denominator == null || denominator.signum() == 0) return null
        return numerator.multiply(BigDecimal(HUNDRED))
            .divide(denominator, 2, RoundingMode.HALF_UP)
    }

    /** 环比（%）：基数为 0 时返回 null */
    private fun changeRate(current: BigDecimal, base: BigDecimal): BigDecimal? {
        if (base.signum() == 0) return null
        return current.subtract(base)
            .multiply(BigDecimal(HUNDRED))
            .divide(base, 2, RoundingMode.HALF_UP)
    }

    private fun monthProgress(date: LocalDate): BigDecimal =
        BigDecimal(date.dayOfMonth.toLong())
            .multiply(BigDecimal(HUNDRED))
            .divide(BigDecimal(date.lengthOfMonth().toLong()), 1, RoundingMode.HALF_UP)

    /** 年时间进度 =（当年第几天 - 1）/ 全年天数 */
    private fun yearProgress(date: LocalDate): BigDecimal =
        BigDecimal((date.dayOfYear - 1).toLong())
            .multiply(BigDecimal(HUNDRED))
            .divide(BigDecimal(date.lengthOfYear().toLong()), 1, RoundingMode.HALF_UP)
}
