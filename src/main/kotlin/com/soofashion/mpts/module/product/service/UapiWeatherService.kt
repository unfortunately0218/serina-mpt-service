package com.soofashion.mpts.module.product.service

import com.fasterxml.jackson.databind.ObjectMapper
import com.soofashion.mpts.module.product.dao.WeatherHistoryMapper
import com.soofashion.mpts.module.product.dao.WeatherHistoryRow
import com.soofashion.mpts.module.system.service.SysConfigService
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * 历史天气（UAPI）+ 本地日缓存。
 *
 * - 接口：GET https://uapis.cn/api/v1/misc/weather/history
 * - 认证：Authorization: Bearer {weather.uapi.key}
 * - 参数：city 中文城市名，start_date / end_date（yyyy-MM-dd），最多回看 366 天
 *
 * 天气是历史事实，按“城市 + 日期”写入 weather_history_daily。
 * 查询时先读库，只对缺失日期调用 UAPI；接口成功但某日无数据时也写入空占位，
 * 避免同一区间反复请求产生费用。
 */
@Service
class UapiWeatherService(
    private val sysConfigService: SysConfigService,
    private val objectMapper: ObjectMapper,
    private val weatherHistoryMapper: WeatherHistoryMapper
) {

    private val log = LoggerFactory.getLogger(UapiWeatherService::class.java)

    private val httpClient: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(6))
        .build()

    /** 默认城市：系统配置优先，缺省杭州市 */
    fun defaultCity(): String =
        sysConfigService.getValue("weather.default.city", "杭州市").trim().ifBlank { "杭州市" }

    fun hasApiKey(): Boolean = apiKey().isNotBlank()

    private fun apiKey(): String =
        sysConfigService.getValue("weather.uapi.key").trim()

    /**
     * 查询历史天气。优先读本地缓存，缺失日期才调用 UAPI。
     * 接口失败不抛异常，返回已有缓存 + message，让销售趋势照常展示。
     */
    fun history(city: String?, start: LocalDate, end: LocalDate): WeatherFetchResult {
        val targetCity = city?.trim().takeUnless { it.isNullOrBlank() } ?: defaultCity()
        if (start.isAfter(end)) return WeatherFetchResult(targetCity, emptyList(), "开始日期不能晚于结束日期")
        if (end.toEpochDay() - start.toEpochDay() + 1 > 366) {
            return WeatherFetchResult(targetCity, emptyList(), "历史天气单次最多查询 366 天")
        }

        val dates = (0L..ChronoUnit.DAYS.between(start, end)).map { start.plusDays(it) }
        val cached = loadCache(targetCity, start, end)
        val missing = dates.filter { it !in cached }
        var message: String? = null

        if (missing.isNotEmpty()) {
            val token = apiKey()
            if (token.isBlank()) {
                message = if (cached.isEmpty()) {
                    "未配置天气 API Key，请在系统配置中填写 weather.uapi.key"
                } else {
                    "部分日期未缓存，且未配置天气 API Key"
                }
            } else {
                groupRanges(missing).forEach { (rangeStart, rangeEnd) ->
                    val outcome = fetch(targetCity, rangeStart, rangeEnd, token)
                    if (!outcome.ok) {
                        if (message == null) message = outcome.message
                    } else {
                        val returned = outcome.days.associateBy { it.date }
                        val rows = (0L..ChronoUnit.DAYS.between(rangeStart, rangeEnd)).map { offset ->
                            val date = rangeStart.plusDays(offset)
                            returned[date]?.toRow(targetCity) ?: emptyRow(targetCity, date)
                        }
                        weatherHistoryMapper.upsertBatch(rows)
                        if (outcome.days.isEmpty() && message == null) {
                            message = "该城市与日期范围没有历史天气数据"
                        }
                    }
                }
            }
        }

        val refreshed = loadCache(targetCity, start, end)
        val days = refreshed.values.filter { it.hasData }.mapNotNull { it.day }.sortedBy { it.date }
        if (days.isEmpty() && message == null) {
            message = "该城市与日期范围没有历史天气数据"
        }
        return WeatherFetchResult(targetCity, days, message)
    }

    private fun loadCache(city: String, start: LocalDate, end: LocalDate): Map<LocalDate, CacheEntry> =
        weatherHistoryMapper.selectRange(city, start, end).mapNotNull { row ->
            val date = toLocalDate(row["stat_date"]) ?: return@mapNotNull null
            val hasData = (row["has_data"] as? Number)?.toInt() != 0
            val day = if (hasData) {
                WeatherDay(
                    date = date,
                    weather = row["weather"]?.toString()?.ifBlank { null },
                    weatherCode = (row["weather_code"] as? Number)?.toInt(),
                    tempMax = (row["temp_max"] as? Number)?.toDouble(),
                    tempMin = (row["temp_min"] as? Number)?.toDouble(),
                    rain = (row["rain"] as? Number)?.toDouble() ?: 0.0,
                    rained = toBoolean(row["rained"])
                )
            } else null
            date to CacheEntry(hasData, day)
        }.toMap()

    private fun fetch(city: String, start: LocalDate, end: LocalDate, token: String): FetchOutcome {
        return try {
            val query = "city=${encode(city)}&start_date=$start&end_date=$end"
            val request = HttpRequest.newBuilder()
                .uri(URI.create("https://uapis.cn/api/v1/misc/weather/history?$query"))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .GET()
                .build()
            val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
            if (response.statusCode() !in 200..299) {
                val message = "天气接口返回 ${response.statusCode()}：${response.body().take(160)}"
                log.warn("查询历史天气失败：{}", message)
                return FetchOutcome(false, emptyList(), message)
            }

            val root = objectMapper.readTree(response.body())
            val daily = root.path("daily").takeIf { it.isArray }
                ?: root.path("days").takeIf { it.isArray }
                ?: objectMapper.createArrayNode()
            val days = daily.mapNotNull { node ->
                val date = node.path("date").asText("").take(10)
                if (date.isBlank()) return@mapNotNull null
                WeatherDay(
                    date = LocalDate.parse(date),
                    weather = node.path("weather").asText("").ifBlank { null },
                    weatherCode = node.path("weather_code").takeIf { !it.isMissingNode }?.asInt(),
                    tempMax = node.path("temp_max").takeIf { !it.isMissingNode }?.asDouble(),
                    tempMin = node.path("temp_min").takeIf { !it.isMissingNode }?.asDouble(),
                    rain = node.path("rain").asDouble(0.0),
                    rained = node.path("rained").asBoolean(false)
                )
            }.filter { !it.date.isBefore(start) && !it.date.isAfter(end) }.sortedBy { it.date }

            FetchOutcome(true, days, if (days.isEmpty()) "该城市与日期范围没有历史天气数据" else null)
        } catch (e: Exception) {
            val message = "天气数据获取失败：${e.message ?: e.javaClass.simpleName}"
            log.warn(message)
            FetchOutcome(false, emptyList(), message)
        }
    }

    private fun WeatherDay.toRow(city: String): WeatherHistoryRow = WeatherHistoryRow(
        city = city,
        statDate = date,
        weather = weather,
        weatherCode = weatherCode,
        tempMax = tempMax?.let { BigDecimal.valueOf(it).setScale(2, RoundingMode.HALF_UP) },
        tempMin = tempMin?.let { BigDecimal.valueOf(it).setScale(2, RoundingMode.HALF_UP) },
        rain = BigDecimal.valueOf(rain).setScale(2, RoundingMode.HALF_UP),
        rained = rained,
        hasData = true,
        source = "uapi"
    )

    /** 接口成功返回但该日没有数据：记空占位，下次不再重复请求这一天 */
    private fun emptyRow(city: String, date: LocalDate): WeatherHistoryRow = WeatherHistoryRow(
        city = city,
        statDate = date,
        weather = null,
        weatherCode = null,
        tempMax = null,
        tempMin = null,
        rain = BigDecimal.ZERO,
        rained = false,
        hasData = false,
        source = "uapi"
    )

    /** 将缺失日期合并为连续区间，减少 UAPI 调用次数 */
    private fun groupRanges(dates: List<LocalDate>): List<Pair<LocalDate, LocalDate>> {
        val sorted = dates.distinct().sorted()
        if (sorted.isEmpty()) return emptyList()
        val result = mutableListOf<Pair<LocalDate, LocalDate>>()
        var rangeStart = sorted.first()
        var rangeEnd = rangeStart
        sorted.drop(1).forEach { date ->
            if (date == rangeEnd.plusDays(1)) {
                rangeEnd = date
            } else {
                result += rangeStart to rangeEnd
                rangeStart = date
                rangeEnd = date
            }
        }
        result += rangeStart to rangeEnd
        return result
    }

    private fun toLocalDate(value: Any?): LocalDate? = when (value) {
        null -> null
        is LocalDate -> value
        is java.sql.Date -> value.toLocalDate()
        is java.util.Date -> value.toInstant().atZone(java.time.ZoneId.of("Asia/Shanghai")).toLocalDate()
        else -> runCatching { LocalDate.parse(value.toString().take(10)) }.getOrNull()
    }

    private fun toBoolean(value: Any?): Boolean = when (value) {
        null -> false
        is Boolean -> value
        is Number -> value.toInt() != 0
        else -> value.toString() == "1" || value.toString().equals("true", ignoreCase = true)
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")

    private data class CacheEntry(val hasData: Boolean, val day: WeatherDay?)

    private data class FetchOutcome(val ok: Boolean, val days: List<WeatherDay>, val message: String?)
}

data class WeatherDay(
    val date: LocalDate,
    val weather: String?,
    val weatherCode: Int?,
    val tempMax: Double?,
    val tempMin: Double?,
    val rain: Double,
    val rained: Boolean
)

data class WeatherFetchResult(
    val city: String,
    val days: List<WeatherDay>,
    val message: String?
)
