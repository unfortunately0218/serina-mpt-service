package com.soofashion.mpts.module.monitor.controller

import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.monitor.service.DataSourceMetricsService
import com.soofashion.mpts.module.monitor.service.HttpMetricsService
import com.soofashion.mpts.module.monitor.service.LogMetricsService
import com.soofashion.mpts.module.monitor.service.MonitorOverviewService
import com.soofashion.mpts.module.monitor.service.RedisMetricsService
import com.soofashion.mpts.module.monitor.service.SystemMetricsService
import com.soofashion.mpts.module.monitor.service.ThreadMetricsService
import com.soofashion.mpts.module.monitor.vo.DataSourceDetailVO
import com.soofashion.mpts.module.monitor.vo.HttpDetailVO
import com.soofashion.mpts.module.monitor.vo.JvmDetailVO
import com.soofashion.mpts.module.monitor.vo.LogPageVO
import com.soofashion.mpts.module.monitor.vo.OverviewVO
import com.soofashion.mpts.module.monitor.vo.RedisDetailVO
import com.soofashion.mpts.module.monitor.vo.RedisKeysVO
import com.soofashion.mpts.module.monitor.vo.SystemDetailVO
import com.soofashion.mpts.module.monitor.vo.ThreadDetailVO
import org.springframework.core.io.FileSystemResource
import org.springframework.core.io.Resource
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.nio.charset.StandardCharsets

/**
 * 服务监控接口，供 service-monitoring 监控端使用。
 *
 * 所有接口都在 /api 下，沿用系统现有 JWT + 来源头 + 签名校验；返回统一 ResponseResult。
 */
@RestController
@RequestMapping("/api/monitor")
class MonitorController(
    private val overviewService: MonitorOverviewService,
    private val systemMetricsService: SystemMetricsService,
    private val threadMetricsService: ThreadMetricsService,
    private val httpMetricsService: HttpMetricsService,
    private val dataSourceMetricsService: DataSourceMetricsService,
    private val redisMetricsService: RedisMetricsService,
    private val logMetricsService: LogMetricsService
) {

    /**
     * 运行总览。
     *
     * 采集与限时缓存在 [MonitorOverviewService] 内完成：磁盘/数据库/Redis 并行采集，
     * 单项超过 1.5 秒即回退上一次缓存，避免某一项卡住把整个接口拖到前端超时。
     */
    @RequiresPermission("monitor:service:view")
    @GetMapping("/overview")
    fun overview(): ResponseResult<OverviewVO> = safe { overviewService.overview() }

    @RequiresPermission("monitor:service:view")
    @GetMapping("/jvm")
    fun jvm(): ResponseResult<JvmDetailVO> = safe { systemMetricsService.jvmDetail() }

    @RequiresPermission("monitor:service:view")
    @GetMapping("/system")
    fun system(): ResponseResult<SystemDetailVO> = safe { systemMetricsService.systemDetail() }

    @RequiresPermission("monitor:service:view")
    @GetMapping("/threads")
    fun threads(@RequestParam(defaultValue = "200") limit: Int): ResponseResult<ThreadDetailVO> =
        safe { threadMetricsService.detail(limit) }

    @RequiresPermission("monitor:service:view")
    @GetMapping("/http")
    fun http(@RequestParam(defaultValue = "30") top: Int): ResponseResult<HttpDetailVO> =
        safe { httpMetricsService.detail(top) }

    @RequiresPermission("monitor:service:view")
    @GetMapping("/datasource")
    fun datasource(): ResponseResult<DataSourceDetailVO> = safe { dataSourceMetricsService.detail() }

    @RequiresPermission("monitor:service:view")
    @GetMapping("/redis")
    fun redis(): ResponseResult<RedisDetailVO> = safe { redisMetricsService.detail() }

    /** Redis 键值对详情：pattern 支持通配符，单次最多返回 limit 个键（上限 1000） */
    @RequiresPermission("monitor:service:redis")
    @GetMapping("/redis/keys")
    fun redisKeys(
        @RequestParam(required = false) pattern: String?,
        @RequestParam(defaultValue = "200") limit: Int
    ): ResponseResult<RedisKeysVO> = safe { redisMetricsService.keys(pattern, limit) }

    @RequiresPermission("monitor:service:log")
    @GetMapping("/logs")
    fun logs(
        @RequestParam(required = false) file: String?,
        @RequestParam(defaultValue = "200") lines: Int,
        @RequestParam(required = false) level: String?,
        @RequestParam(required = false) keyword: String?
    ): ResponseResult<LogPageVO> = safe {
        logMetricsService.page(file, lines, level, keyword)
    }

    @RequiresPermission("monitor:service:log")
    @GetMapping("/logs/download")
    fun download(@RequestParam file: String): ResponseEntity<Resource> {
        val path = logMetricsService.resolve(file) ?: return ResponseEntity.notFound().build()
        val disposition = ContentDisposition.attachment()
            .filename(path.fileName.toString(), StandardCharsets.UTF_8)
            .build()
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
            .contentType(MediaType.parseMediaType("text/plain;charset=UTF-8"))
            .body(FileSystemResource(path))
    }

    private fun <T> safe(action: () -> T): ResponseResult<T> {
        return try {
            ResponseResult.success(action())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "监控数据获取失败")
        }
    }
}
