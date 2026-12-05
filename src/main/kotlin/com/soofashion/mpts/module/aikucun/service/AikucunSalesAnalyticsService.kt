package com.soofashion.mpts.module.aikucun.service

import com.soofashion.mpts.module.aikucun.dao.AikucunSalesAnalyticsMapper
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesActivityItem
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesActivityResponse
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesCategoryOption
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesDimensionItem
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesDimensionResponse
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesDimensionRow
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesOverviewVO
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesProductItem
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesProductPage
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesRegionItem
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesRegionResponse
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesRegionRow
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesStatusPoint
import com.soofashion.mpts.module.aikucun.dto.AikucunSalesTrendPoint
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/**
 * 爱库存销售分析（只读）。
 *
 * 默认区间为最近 30 天（含今天）；所有金额均按下单时间口径聚合。
 */
@Service
class AikucunSalesAnalyticsService(
    private val mapper: AikucunSalesAnalyticsMapper
) {

    fun overview(startDate: LocalDate?, endDate: LocalDate?): AikucunSalesOverviewVO {
        val (start, end) = normalize(startDate, endDate)
        val startTime = start.atStartOfDay()
        val endTime = end.plusDays(1).atStartOfDay()
        val totals = mapper.selectTotals(startTime, endTime)
        val trendRows = mapper.selectTrend(startTime, endTime).associateBy { it.statDate }
        val trend = generateSequence(start) { it.plusDays(1) }
            .takeWhile { !it.isAfter(end) }
            .map { date ->
                val row = trendRows[date]
                AikucunSalesTrendPoint(
                    statDate = date,
                    orderCount = row?.orderCount ?: 0,
                    quantity = row?.quantity ?: 0,
                    salesAmount = row?.salesAmount ?: BigDecimal.ZERO
                )
            }
            .toList()
        val status = mapper.selectStatusDistribution(startTime, endTime)
            .mapNotNull { row ->
                row.status?.let {
                    AikucunSalesStatusPoint(
                        status = it,
                        orderCount = row.orderCount,
                        salesAmount = row.salesAmount
                    )
                }
            }
        val categories = toDimensionItems(
            mapper.selectCategoryRows(startTime, endTime),
            totals.salesAmount
        )
        val provinces = toRegionItems(
            mapper.selectProvinceRows(startTime, endTime),
            totals.salesAmount
        )
        return AikucunSalesOverviewVO(
            startDate = start,
            endDate = end,
            orderCount = totals.orderCount,
            buyerCount = totals.buyerCount,
            productCount = totals.productCount,
            quantity = totals.quantity,
            salesAmount = totals.salesAmount,
            grossQuantity = totals.grossQuantity,
            grossSalesAmount = totals.grossSalesAmount,
            refundAmount = totals.refundAmount,
            avgOrderAmount = divide(totals.salesAmount, totals.orderCount),
            avgItemPrice = divide(totals.salesAmount, totals.quantity),
            trend = trend,
            statusDistribution = status,
            topCategories = categories.take(10),
            topProvinces = provinces.take(10)
        )
    }

    fun activities(startDate: LocalDate?, endDate: LocalDate?): AikucunSalesActivityResponse {
        val (start, end) = normalize(startDate, endDate)
        val startTime = start.atStartOfDay()
        val endTime = end.plusDays(1).atStartOfDay()
        val totals = mapper.selectTotals(startTime, endTime)
        val rows = mapper.selectActivityRows(startTime, endTime)
        return AikucunSalesActivityResponse(
            startDate = start,
            endDate = end,
            totalSalesAmount = totals.salesAmount,
            activitySalesAmount = rows.fold(BigDecimal.ZERO) { acc, row -> acc + row.salesAmount },
            activityOrderCount = rows.sumOf { it.orderCount },
            activityCount = rows.size.toLong(),
            rows = rows.map { row ->
                AikucunSalesActivityItem(
                    activityId = row.activityId,
                    activityName = row.activityName?.takeIf { it.isNotBlank() },
                    firstOrderTime = row.firstOrderTime,
                    lastOrderTime = row.lastOrderTime,
                    orderCount = row.orderCount,
                    buyerCount = row.buyerCount,
                    productCount = row.productCount,
                    quantity = row.quantity,
                    salesAmount = row.salesAmount,
                    refundAmount = row.refundAmount,
                    avgOrderAmount = divide(row.salesAmount, row.orderCount),
                    share = percentage(row.salesAmount, totals.salesAmount)
                )
            }
        )
    }

    fun categories(
        startDate: LocalDate?,
        endDate: LocalDate?,
        dimension: String?
    ): AikucunSalesDimensionResponse {
        val (start, end) = normalize(startDate, endDate)
        val startTime = start.atStartOfDay()
        val endTime = end.plusDays(1).atStartOfDay()
        val brand = dimension.equals("brand", ignoreCase = true)
        val rows = if (brand) mapper.selectBrandRows(startTime, endTime)
        else mapper.selectCategoryRows(startTime, endTime)
        val totals = mapper.selectTotals(startTime, endTime)
        return AikucunSalesDimensionResponse(
            startDate = start,
            endDate = end,
            dimension = if (brand) "brand" else "category",
            totalSalesAmount = totals.salesAmount,
            totalQuantity = totals.quantity,
            totalOrderCount = totals.orderCount,
            rows = toDimensionItems(rows, totals.salesAmount)
        )
    }

    fun regions(
        startDate: LocalDate?,
        endDate: LocalDate?,
        dimension: String?
    ): AikucunSalesRegionResponse {
        val (start, end) = normalize(startDate, endDate)
        val startTime = start.atStartOfDay()
        val endTime = end.plusDays(1).atStartOfDay()
        val city = dimension.equals("city", ignoreCase = true)
        val rows = if (city) mapper.selectCityRows(startTime, endTime)
        else mapper.selectProvinceRows(startTime, endTime)
        val totals = mapper.selectTotals(startTime, endTime)
        return AikucunSalesRegionResponse(
            startDate = start,
            endDate = end,
            dimension = if (city) "city" else "province",
            totalSalesAmount = totals.salesAmount,
            totalQuantity = totals.quantity,
            totalOrderCount = totals.orderCount,
            rows = toRegionItems(rows, totals.salesAmount)
        )
    }

    fun products(
        startDate: LocalDate?,
        endDate: LocalDate?,
        pageNum: Long,
        pageSize: Long,
        keyword: String?,
        categories: List<String>?,
        styleNos: List<String>?,
        itemCodes: List<String>?,
        sortBy: String?
    ): AikucunSalesProductPage {
        val (start, end) = normalize(startDate, endDate)
        val startTime = start.atStartOfDay()
        val endTime = end.plusDays(1).atStartOfDay()
        val page = pageNum.coerceAtLeast(1)
        val size = pageSize.coerceIn(1, 200)
        val sort = when (sortBy) {
            "quantity" -> "quantity"
            "orderCount" -> "orderCount"
            else -> "salesAmount"
        }
        val categoryPaths = categories
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.distinct()
            ?.takeIf { it.isNotEmpty() }
        val keywordParam = keyword?.trim()?.takeIf { it.isNotEmpty() }
        val styleNoFilter = normalizeList(styleNos)
        val itemCodeFilter = normalizeList(itemCodes)
        val total = mapper.countProducts(
            startTime, endTime, keywordParam, categoryPaths, styleNoFilter, itemCodeFilter
        )
        val rows = mapper.selectProductRows(
            startTime,
            endTime,
            keywordParam,
            categoryPaths,
            styleNoFilter,
            itemCodeFilter,
            sort,
            (page - 1) * size,
            size
        ).map { row ->
            AikucunSalesProductItem(
                spuKey = row.spuKey ?: "-",
                goodsName = row.goodsName,
                itemCode = row.itemCode,
                merStyleNo = row.merStyleNo,
                barcode = row.barcode,
                brandName = row.brandName,
                category = row.category,
                categoryPath = row.categoryPath,
                goodsImage = row.goodsImage,
                orderCount = row.orderCount,
                quantity = row.quantity,
                salesAmount = row.salesAmount,
                refundAmount = row.refundAmount,
                avgPrice = divide(row.salesAmount, row.quantity)
            )
        }
        return AikucunSalesProductPage(
            startDate = start,
            endDate = end,
            pageNum = page,
            pageSize = size,
            total = total,
            rows = rows
        )
    }

    fun productCategories(startDate: LocalDate?, endDate: LocalDate?): List<AikucunSalesCategoryOption> {
        val (start, end) = normalize(startDate, endDate)
        return mapper.selectCategoryOptions(start.atStartOfDay(), end.plusDays(1).atStartOfDay()).map { row ->
            AikucunSalesCategoryOption(
                name = row.name.ifBlank { "-" },
                path = row.path,
                productCount = row.productCount
            )
        }
    }

    private fun toDimensionItems(
        rows: List<AikucunSalesDimensionRow>,
        total: BigDecimal
    ): List<AikucunSalesDimensionItem> = rows.map { row ->
        AikucunSalesDimensionItem(
            name = row.dimensionName.ifBlank { "未分类" },
            fullName = row.fullName?.takeIf { it.isNotBlank() },
            orderCount = row.orderCount,
            quantity = row.quantity,
            salesAmount = row.salesAmount,
            refundAmount = row.refundAmount,
            share = percentage(row.salesAmount, total),
            avgPrice = divide(row.salesAmount, row.quantity)
        )
    }

    private fun toRegionItems(
        rows: List<AikucunSalesRegionRow>,
        total: BigDecimal
    ): List<AikucunSalesRegionItem> = rows.map { row ->
        val city = row.city.takeIf { it.isNotBlank() }
        AikucunSalesRegionItem(
            province = row.province,
            city = city,
            name = if (city == null) row.province else "${row.province} / $city",
            orderCount = row.orderCount,
            quantity = row.quantity,
            salesAmount = row.salesAmount,
            refundAmount = row.refundAmount,
            share = percentage(row.salesAmount, total)
        )
    }

    private fun normalize(startDate: LocalDate?, endDate: LocalDate?): Pair<LocalDate, LocalDate> {
        val now = LocalDate.now()
        val start = startDate ?: (endDate ?: now).minusDays(DEFAULT_DAYS - 1)
        val end = endDate ?: now
        return if (start.isAfter(end)) end to start else start to end
    }

    private fun normalizeList(values: List<String>?): List<String>? =
        values?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.distinct()
            ?.takeIf { it.isNotEmpty() }

    private fun divide(amount: BigDecimal, count: Long): BigDecimal =
        if (count <= 0) BigDecimal.ZERO
        else amount.divide(BigDecimal.valueOf(count), 2, RoundingMode.HALF_UP)

    private fun percentage(part: BigDecimal, total: BigDecimal): BigDecimal =
        if (total.signum() == 0) BigDecimal.ZERO
        else part.multiply(BigDecimal.valueOf(100))
            .divide(total, 2, RoundingMode.HALF_UP)

    companion object {
        private const val DEFAULT_DAYS = 30L
    }
}
