package com.soofashion.mpts.module.product.controller

import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.product.dto.ProductPriceTemplateFile
import com.soofashion.mpts.module.product.service.UapiDistrictService
import com.soofashion.mpts.module.product.service.UapiWeatherService
import com.soofashion.mpts.module.product.service.VipPricePlanService
import com.soofashion.mpts.module.product.service.VipWeatherTrendService
import com.soofashion.mpts.module.product.service.WeatherCityOption
import com.soofashion.mpts.module.product.service.WeatherProvinceOption
import com.soofashion.mpts.module.product.vo.VipWeatherTrendVO
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * 天气销售变化分析（独立数据分析页）
 *
 * 销售指标来自罗盘货号销售明细；历史天气来自 UAPI，并落库缓存，
 * 同一城市同一日期不会重复调用第三方接口。
 */
@RestController
@RequestMapping("/api/weather-sales-trend")
class WeatherSalesTrendController(
    private val trendService: VipWeatherTrendService,
    private val weatherService: UapiWeatherService,
    private val districtService: UapiDistrictService,
    private val planService: VipPricePlanService
) {

    /** 默认城市与 API Key 配置状态（不返回 Key 本身） */
    @RequiresPermission("compass:analysis:weather:view")
    @GetMapping("/config")
    fun config(): ResponseResult<Map<String, Any?>> {
        return try {
            ResponseResult.success(
                mapOf(
                    "city" to weatherService.defaultCity(),
                    "hasApiKey" to weatherService.hasApiKey(),
                    "latestSalesDate" to trendService.latestSalesDate()
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询天气配置失败")
        }
    }

    /** 省级列表（固定行政区划，前端用于级联选择，不需要用户手输；系统设置里配置默认城市也复用） */
    @RequiresPermission("compass:analysis:weather:view", "system:config:view")
    @GetMapping("/provinces")
    fun provinces(): ResponseResult<List<WeatherProvinceOption>> {
        return ResponseResult.success(districtService.provinces())
    }

    /** 城市下拉：按省级 adcode 拉取 UAPI 下级城市；也兼容关键词搜索（用于定位默认城市所属省份） */
    @RequiresPermission("compass:analysis:weather:view", "system:config:view")
    @GetMapping("/cities")
    fun cities(
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) provinceAdcode: String?
    ): ResponseResult<List<WeatherCityOption>> {
        return try {
            val items = if (!provinceAdcode.isNullOrBlank()) {
                districtService.searchCitiesByProvince(provinceAdcode)
            } else {
                districtService.searchCities(keyword)
            }
            ResponseResult.success(items)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询城市失败")
        }
    }

    /** 三级品类下拉选项（独立页面不复用价格体系权限） */
    @RequiresPermission("compass:analysis:weather:view")
    @GetMapping("/categories")
    fun categories(): ResponseResult<List<String>> {
        return try {
            ResponseResult.success(planService.categories())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询三级品类失败")
        }
    }

    /** 逐日天气 + 销售指标 */
    @RequiresPermission("compass:analysis:weather:view")
    @PostMapping("/trend")
    fun trend(@RequestBody request: WeatherTrendRequest): ResponseResult<VipWeatherTrendVO> {
        return try {
            ResponseResult.success(
                trendService.query(
                    request.city, request.startDate, request.endDate,
                    request.osns, request.msns, request.categories
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询天气销售趋势失败")
        }
    }

    /** 导出逐日明细（导出权限独立控制） */
    @OperationLog(module = "数据分析", action = "导出天气销售变化分析")
    @RequiresPermission("compass:analysis:weather:export")
    @PostMapping("/trend/export")
    fun export(@RequestBody request: WeatherTrendRequest): ResponseEntity<*> {
        return try {
            val file = trendService.export(
                request.city, request.startDate, request.endDate,
                request.osns, request.msns, request.categories, request.metrics
            )
            xlsxResponse(file)
        } catch (e: Exception) {
            ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ResponseResult.error<Any>(e.message ?: "导出天气销售趋势失败"))
        }
    }

    private fun xlsxResponse(file: ProductPriceTemplateFile): ResponseEntity<*> {
        val encoded = URLEncoder.encode(file.fileName, StandardCharsets.UTF_8).replace("+", "%20")
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''$encoded")
            .contentType(
                MediaType.parseMediaType(
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                )
            )
            .body(file.content)
    }

    data class WeatherTrendRequest(
        val city: String? = null,
        val startDate: String? = null,
        val endDate: String? = null,
        val osns: List<String>? = null,
        val msns: List<String>? = null,
        val categories: List<String>? = null,
        val metrics: List<String>? = null
    )
}

