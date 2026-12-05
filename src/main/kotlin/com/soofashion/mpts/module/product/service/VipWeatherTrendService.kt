package com.soofashion.mpts.module.product.service

import com.soofashion.mpts.module.product.dao.VipWeatherTrendMapper
import com.soofashion.mpts.module.product.dto.ProductPriceTemplateFile
import com.soofashion.mpts.module.product.vo.VipWeatherTrendDay
import com.soofashion.mpts.module.product.vo.VipWeatherTrendSummary
import com.soofashion.mpts.module.product.vo.VipWeatherTrendVO
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.springframework.stereotype.Service
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * 天气销售变化对比趋势
 *
 * 销售指标按日聚合 compass_sku_sales（货号粒度），再与 UAPI 历史天气按日期对齐。
 * 销售额/销量/曝光 UV/商详 UV 为日汇总；点击率、转化率按日汇总后再相除，避免日比率简单平均。
 */
@Service
class VipWeatherTrendService(
    private val trendMapper: VipWeatherTrendMapper,
    private val weatherService: UapiWeatherService
) {

    companion object {
        const val METRIC_SALES_AMOUNT = "salesAmount"
        const val METRIC_SALES_QTY = "salesQty"
        const val METRIC_EXPOSURE_UV = "exposureUv"
        const val METRIC_DETAIL_UV = "detailUv"
        const val METRIC_CLICK_RATE = "clickRate"
        const val METRIC_CONVERSION_RATE = "conversionRate"

        private val METRIC_LABELS = linkedMapOf(
            METRIC_SALES_AMOUNT to "销售额(元)",
            METRIC_SALES_QTY to "销售量",
            METRIC_EXPOSURE_UV to "曝光UV",
            METRIC_DETAIL_UV to "商详UV",
            METRIC_CLICK_RATE to "点击率(%)",
            METRIC_CONVERSION_RATE to "转化率(%)"
        )

        private val METRIC_ORDER = METRIC_LABELS.keys.toList()
        private val DATE_FORMAT = DateTimeFormatter.ISO_LOCAL_DATE
        private val ZONE = ZoneId.of("Asia/Shanghai")
        private const val MAX_DAYS = 366L
    }

    private data class Range(val start: LocalDate, val end: LocalDate)

    /** 罗盘销售最新日期；前端用它作为默认结束日期，避免尾部未导入日期显示为 0 */
    fun latestSalesDate(): String? = trendMapper.selectMaxStatDate()?.toString()

    fun query(
        city: String?,
        startDate: String?,
        endDate: String?,
        osns: List<String>?,
        msns: List<String>?,
        categories: List<String>?
    ): VipWeatherTrendVO {
        val range = resolveRange(startDate, endDate)
        val targetCity = city?.trim().takeUnless { it.isNullOrBlank() } ?: weatherService.defaultCity()
        val weather = weatherService.history(targetCity, range.start, range.end)

        val rows = trendMapper.selectDaily(
            range.start,
            range.end,
            cleanCodes(osns),
            cleanCodes(msns),
            cleanNames(categories)
        )
        val salesByDate = rows.mapNotNull { row ->
            val date = toLocalDate(row["stat_date"]) ?: return@mapNotNull null
            date to SalesCell(
                amount = decimal(row["sales_amount"]),
                qty = long(row["sales_qty"]),
                exposure = long(row["exposure_uv"]),
                detail = long(row["detail_uv"])
            )
        }.toMap()
        val weatherByDate = weather.days.associateBy { it.date }

        val days = (0L..ChronoUnit.DAYS.between(range.start, range.end)).map { offset ->
            val date = range.start.plusDays(offset)
            val sales = salesByDate[date] ?: SalesCell()
            val dayWeather = weatherByDate[date]
            VipWeatherTrendDay(
                date = date.format(DATE_FORMAT),
                weather = dayWeather?.weather,
                weatherCode = dayWeather?.weatherCode,
                tempMax = dayWeather?.tempMax,
                tempMin = dayWeather?.tempMin,
                rain = dayWeather?.rain ?: 0.0,
                rained = dayWeather?.rained ?: false,
                salesAmount = sales.amount,
                salesQty = sales.qty,
                exposureUv = sales.exposure,
                detailUv = sales.detail,
                clickRate = ratio(sales.detail, sales.exposure),
                conversionRate = ratio(sales.qty, sales.detail)
            )
        }

        val totalAmount = days.fold(BigDecimal.ZERO) { acc, day -> acc + day.salesAmount }
        val totalQty = days.sumOf { it.salesQty }
        val totalExposure = days.sumOf { it.exposureUv }
        val totalDetail = days.sumOf { it.detailUv }
        val temps = weather.days.mapNotNull { it.tempMax }
        val summary = VipWeatherTrendSummary(
            salesAmount = totalAmount,
            salesQty = totalQty,
            exposureUv = totalExposure,
            detailUv = totalDetail,
            clickRate = ratio(totalDetail, totalExposure),
            conversionRate = ratio(totalQty, totalDetail),
            rainyDays = weather.days.count { it.rained || it.rain > 0 },
            avgTempMax = if (temps.isEmpty()) null else temps.average().let {
                BigDecimal.valueOf(it).setScale(1, RoundingMode.HALF_UP).toDouble()
            },
            totalRain = BigDecimal.valueOf(weather.days.sumOf { it.rain })
                .setScale(1, RoundingMode.HALF_UP).toDouble()
        )

        return VipWeatherTrendVO(
            city = targetCity,
            startDate = range.start.format(DATE_FORMAT),
            endDate = range.end.format(DATE_FORMAT),
            weatherAvailable = weather.days.isNotEmpty(),
            weatherMessage = weather.message,
            days = days,
            summary = summary
        )
    }

    /** 导出当前筛选范围的逐日明细；指标列按前端选择的维度输出 */
    fun export(
        city: String?,
        startDate: String?,
        endDate: String?,
        osns: List<String>?,
        msns: List<String>?,
        categories: List<String>?,
        metrics: List<String>?
    ): ProductPriceTemplateFile {
        val data = query(city, startDate, endDate, osns, msns, categories)
        val selected = metrics.orEmpty().map { it.trim() }.filter { it in METRIC_ORDER }.distinct()
            .ifEmpty { listOf(METRIC_SALES_AMOUNT, METRIC_SALES_QTY) }

        val headers = mutableListOf("日期", "天气", "最高温(℃)", "最低温(℃)", "降雨量(mm)", "是否降雨")
        headers += selected.map { METRIC_LABELS.getValue(it) }

        val rows = data.days.map { day ->
            val row = mutableListOf<Any?>(
                day.date,
                day.weather.orEmpty(),
                day.tempMax,
                day.tempMin,
                day.rain,
                if (day.rained || day.rain > 0) "是" else "否"
            )
            selected.forEach { metric ->
                row += when (metric) {
                    METRIC_SALES_AMOUNT -> day.salesAmount
                    METRIC_SALES_QTY -> day.salesQty
                    METRIC_EXPOSURE_UV -> day.exposureUv
                    METRIC_DETAIL_UV -> day.detailUv
                    METRIC_CLICK_RATE -> percent(day.clickRate)
                    METRIC_CONVERSION_RATE -> percent(day.conversionRate)
                    else -> null
                }
            }
            row
        }

        val fileCity = data.city.replace(Regex("[\\\\/:*?\"<>|\\s]"), "")
        return ProductPriceTemplateFile(
            "天气销售趋势-${fileCity}-${data.startDate}-${data.endDate}.xlsx",
            buildXlsx(headers, rows)
        )
    }

    private fun resolveRange(startDate: String?, endDate: String?): Range {
        val today = LocalDate.now(ZONE)
        val defaultEnd = today.minusDays(1)
        val end = parseDate(endDate) ?: defaultEnd
        val start = parseDate(startDate) ?: end.minusDays(29)
        if (start.isAfter(end)) throw IllegalArgumentException("开始日期不能晚于结束日期")
        if (end.isAfter(defaultEnd)) throw IllegalArgumentException("结束日期不能晚于昨天")
        val span = ChronoUnit.DAYS.between(start, end) + 1
        if (span > MAX_DAYS) throw IllegalArgumentException("日期范围最多 366 天")
        return Range(start, end)
    }

    private fun parseDate(value: String?): LocalDate? {
        val text = value?.trim().orEmpty()
        if (text.isBlank()) return null
        return try {
            LocalDate.parse(text.take(10), DATE_FORMAT)
        } catch (e: Exception) {
            throw IllegalArgumentException("日期格式不正确：$text")
        }
    }

    private fun cleanCodes(values: List<String>?): List<String>? =
        values.orEmpty().asSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .toList()
            .takeIf { it.isNotEmpty() }

    private fun cleanNames(values: List<String>?): List<String>? =
        values.orEmpty().asSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .toList()
            .takeIf { it.isNotEmpty() }

    private fun decimal(value: Any?): BigDecimal = when (value) {
        null -> BigDecimal.ZERO
        is BigDecimal -> value
        is Number -> BigDecimal.valueOf(value.toDouble())
        else -> value.toString().toBigDecimalOrNull() ?: BigDecimal.ZERO
    }

    private fun long(value: Any?): Long = when (value) {
        null -> 0L
        is Number -> value.toLong()
        else -> value.toString().toLongOrNull() ?: 0L
    }

    private fun ratio(numerator: Long, denominator: Long): BigDecimal {
        if (denominator <= 0L) return BigDecimal.ZERO.setScale(6, RoundingMode.HALF_UP)
        return BigDecimal.valueOf(numerator)
            .divide(BigDecimal.valueOf(denominator), 6, RoundingMode.HALF_UP)
    }

    private fun percent(rate: BigDecimal): BigDecimal =
        rate.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP)

    private fun toLocalDate(value: Any?): LocalDate? = when (value) {
        null -> null
        is LocalDate -> value
        is java.sql.Date -> value.toLocalDate()
        is java.util.Date -> value.toInstant().atZone(ZONE).toLocalDate()
        else -> runCatching { LocalDate.parse(value.toString().take(10)) }.getOrNull()
    }

    private data class SalesCell(
        val amount: BigDecimal = BigDecimal.ZERO,
        val qty: Long = 0L,
        val exposure: Long = 0L,
        val detail: Long = 0L
    )

    private fun buildXlsx(headers: List<String>, data: List<List<Any?>>): ByteArray {
        XSSFWorkbook().use { wb ->
            val sheet = wb.createSheet("天气销售趋势")
            val head = sheet.createRow(0)
            headers.forEachIndexed { index, title -> head.createCell(index).setCellValue(title) }
            data.forEachIndexed { rowIndex, values ->
                val row = sheet.createRow(rowIndex + 1)
                values.forEachIndexed { col, value ->
                    val cell = row.createCell(col)
                    when (value) {
                        null -> Unit
                        is Int -> cell.setCellValue(value.toDouble())
                        is Long -> cell.setCellValue(value.toDouble())
                        is Double -> cell.setCellValue(value)
                        is BigDecimal -> cell.setCellValue(value.toDouble())
                        else -> cell.setCellValue(value.toString())
                    }
                }
            }
            ByteArrayOutputStream().use { out ->
                wb.write(out)
                return out.toByteArray()
            }
        }
    }
}
