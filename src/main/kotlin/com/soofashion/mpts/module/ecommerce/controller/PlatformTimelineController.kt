package com.soofashion.mpts.module.ecommerce.controller

import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.ecommerce.dto.PlatformTimelineResponse
import com.soofashion.mpts.module.ecommerce.service.PlatformTimelineService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 平台销售对比时间轴：唯品会 / 天猫 / 拼多多 / 爱库存按同一维度逐日对比。
 * 未传日期区间时默认取所选平台最近 14 个有数据的日期。
 */
@RestController
@RequestMapping("/api/ecommerce")
class PlatformTimelineController(
    private val service: PlatformTimelineService
) {

    private val dateFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    @RequiresPermission("ecommerce:platform-timeline:view")
    @GetMapping("/platform-timeline")
    fun timeline(
        @RequestParam(required = false) days: Int?,
        @RequestParam(required = false) startDate: String?,
        @RequestParam(required = false) endDate: String?,
        @RequestParam(required = false) platforms: String?,
        @RequestParam(required = false) shops: String?
    ): ResponseResult<PlatformTimelineResponse> {
        return try {
            ResponseResult.success(
                service.timeline(
                    days, parseDate(startDate), parseDate(endDate),
                    parseList(platforms), parseList(shops)
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载平台销售对比时间轴失败")
        }
    }

    private fun parseList(text: String?): List<String>? =
        text?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.takeIf { it.isNotEmpty() }

    private fun parseDate(text: String?): LocalDate? {
        if (text.isNullOrBlank()) return null
        val trimmed = text.trim().take(10)
        return runCatching { LocalDate.parse(trimmed, dateFmt) }.getOrNull()
    }
}
