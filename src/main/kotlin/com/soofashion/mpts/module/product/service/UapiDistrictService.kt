package com.soofashion.mpts.module.product.service

import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

/**
 * UAPI 行政区划查询，用于天气分析页的城市下拉。
 *
 * 接口：GET https://uapis.cn/api/v1/misc/district?keywords=杭州&limit=20
 * - 无需 API Key
 * - 每次 2 积分，因此按关键词做 6 小时内存缓存，前端再做 350ms 防抖
 */
@Service
class UapiDistrictService(
    private val objectMapper: ObjectMapper
) {

    private val log = LoggerFactory.getLogger(UapiDistrictService::class.java)
    private val httpClient: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(6))
        .build()

    private val cache = ConcurrentHashMap<String, CachedCities>()
    private val ttlMillis = Duration.ofHours(6).toMillis()

    fun searchCities(keyword: String?, limit: Int = 20): List<WeatherCityOption> {
        val query = keyword?.trim().orEmpty()
        if (query.isBlank()) return emptyList()
        val cacheKey = query.lowercase()
        val now = System.currentTimeMillis()
        cache[cacheKey]?.takeIf { now - it.at < ttlMillis }?.let { return it.items }

        val items = fetch("https://uapis.cn/api/v1/misc/district?keywords=${encode(query)}&limit=${limit.coerceIn(1, 100)}", limit)
        if (items.isNotEmpty()) {
            cache[cacheKey] = CachedCities(now, items)
        }
        return items
    }

    /** 按省级 adcode 拉取下级城市；省份列表本身是固定区划，不需要每次请求 UAPI */
    fun searchCitiesByProvince(provinceAdcode: String?, limit: Int = 100): List<WeatherCityOption> {
        val adcode = provinceAdcode?.trim().orEmpty()
        if (adcode.isBlank()) return emptyList()
        val cacheKey = "province:$adcode"
        val now = System.currentTimeMillis()
        cache[cacheKey]?.takeIf { now - it.at < ttlMillis }?.let { return it.items }

        val items = fetch(
            "https://uapis.cn/api/v1/misc/district?adcode=${encode(adcode)}&level=city&limit=${limit.coerceIn(1, 100)}",
            limit
        )
        if (items.isNotEmpty()) {
            cache[cacheKey] = CachedCities(now, items)
        }
        return items
    }

    fun provinces(): List<WeatherProvinceOption> = PROVINCES

    private fun fetch(url: String, limit: Int): List<WeatherCityOption> {
        return try {
            val request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json")
                .GET()
                .build()
            val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
            if (response.statusCode() !in 200..299) {
                log.warn("查询城市失败：HTTP {} {}", response.statusCode(), response.body().take(160))
                return emptyList()
            }
            val results = objectMapper.readTree(response.body()).path("results")
            if (!results.isArray) return emptyList()
            results.mapNotNull { node ->
                if (node.path("level").asText("") != "city") return@mapNotNull null
                val name = node.path("name").asText("").trim()
                if (name.isBlank()) return@mapNotNull null
                WeatherCityOption(
                    name = name,
                    province = node.path("province").asText("").ifBlank { null },
                    country = node.path("country").asText("").ifBlank { null }
                )
            }.distinctBy { it.name }.take(limit)
        } catch (e: Exception) {
            log.warn("查询城市失败：{}", e.message ?: e.javaClass.simpleName)
            emptyList()
        }
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")

    private data class CachedCities(val at: Long, val items: List<WeatherCityOption>)

    companion object {
        /** 中国省级行政区划固定列表，adcode 用于向 UAPI 查询下级城市 */
        private val PROVINCES = listOf(
            WeatherProvinceOption("北京市", "110000"),
            WeatherProvinceOption("天津市", "120000"),
            WeatherProvinceOption("河北省", "130000"),
            WeatherProvinceOption("山西省", "140000"),
            WeatherProvinceOption("内蒙古自治区", "150000"),
            WeatherProvinceOption("辽宁省", "210000"),
            WeatherProvinceOption("吉林省", "220000"),
            WeatherProvinceOption("黑龙江省", "230000"),
            WeatherProvinceOption("上海市", "310000"),
            WeatherProvinceOption("江苏省", "320000"),
            WeatherProvinceOption("浙江省", "330000"),
            WeatherProvinceOption("安徽省", "340000"),
            WeatherProvinceOption("福建省", "350000"),
            WeatherProvinceOption("江西省", "360000"),
            WeatherProvinceOption("山东省", "370000"),
            WeatherProvinceOption("河南省", "410000"),
            WeatherProvinceOption("湖北省", "420000"),
            WeatherProvinceOption("湖南省", "430000"),
            WeatherProvinceOption("广东省", "440000"),
            WeatherProvinceOption("广西壮族自治区", "450000"),
            WeatherProvinceOption("海南省", "460000"),
            WeatherProvinceOption("重庆市", "500000"),
            WeatherProvinceOption("四川省", "510000"),
            WeatherProvinceOption("贵州省", "520000"),
            WeatherProvinceOption("云南省", "530000"),
            WeatherProvinceOption("西藏自治区", "540000"),
            WeatherProvinceOption("陕西省", "610000"),
            WeatherProvinceOption("甘肃省", "620000"),
            WeatherProvinceOption("青海省", "630000"),
            WeatherProvinceOption("宁夏回族自治区", "640000"),
            WeatherProvinceOption("新疆维吾尔自治区", "650000"),
            WeatherProvinceOption("台湾省", "710000"),
            WeatherProvinceOption("香港特别行政区", "810000"),
            WeatherProvinceOption("澳门特别行政区", "820000")
        )
    }
}

data class WeatherProvinceOption(
    val name: String,
    val adcode: String
)

data class WeatherCityOption(
    val name: String,
    val province: String?,
    val country: String?
)
