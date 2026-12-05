package com.soofashion.mpts.module.compass.controller

import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.compass.dto.CompassDashboardOverview
import com.soofashion.mpts.module.compass.service.CompassDashboardService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * 首页罗盘看板（按 dashboard 菜单权限鉴权）。
 */
@RestController
@RequestMapping("/api/compass/dashboard")
class CompassDashboardController(
    private val service: CompassDashboardService
) {

    @RequiresPermission("dashboard:console:view")
    @GetMapping("/overview")
    fun overview(
        @RequestParam(defaultValue = "14") days: Int
    ): ResponseResult<CompassDashboardOverview> {
        return try {
            ResponseResult.success(service.overview(days))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载唯品会看板失败")
        }
    }
}
