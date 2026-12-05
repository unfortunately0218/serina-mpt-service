package com.soofashion.mpts.module.monitor.controller

import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.monitor.service.DataSourceMetricsService
import com.soofashion.mpts.module.monitor.service.HttpMetricsService
import com.soofashion.mpts.module.monitor.service.LogMetricsService
import com.soofashion.mpts.module.monitor.service.RedisMetricsService
import com.soofashion.mpts.module.monitor.service.SystemMetricsService
import com.soofashion.mpts.module.monitor.service.ThreadMetricsService
import com.soofashion.mpts.module.monitor.vo.DataSourceDetailVO
import com.soofashion.mpts.module.monitor.vo.HealthVO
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
    private val systemMetricsService: SystemMetricsService,
    private val threadMetricsService: ThreadMetricsService,
    private val httpMetricsService: HttpMetricsService,
    private val dataSourceMetricsService: DataSourceMetricsService,
    private val redisMetricsService: RedisMetricsService,
    private val logMetricsService: LogMetricsService
) {

    @RequiresPermission("monitor:service:view")
    @GetMapping("/overview")
    fun overview(): ResponseResult<OverviewVO> = safe {
        val app = systemMetricsService.appInfo()
        val os = systemMetricsService.osInfo()
        val cpu = systemMetricsService.cpu()
        val memory = systemMetricsService.memory()
        val jvm = systemMetricsService.jvmSummary()
        val disks = systemMetricsService.disks()
        val datasource = dataSourceMetricsService.summary()
        val redis = redisMetricsService.summary()
        val http = httpMetricsService.summary()

        val issues = ArrayList<String>()
        if (jvm.heapUsagePercent >= 85.0) issues.add("JVM 堆内存使用率 ${jvm.heapUsagePercent}%")
        if (!datasource.available) issues.add("数据库连接不可用")
        if (!redis.available) issues.add("Redis 不可用")
        if (cpu.systemCpuLoad >= 0.9) issues.add("系统 CPU 负载 ${(cpu.systemCpuLoad * 100).toInt()}%")
        disks.filter { it.usagePercent >= 90.0 }.forEach {
            issues.add("磁盘 ${it.path} 使用率 ${it.usagePercent}%")
        }

        val status = when {
            !datasource.available || !redis.available -> "DOWN"
            issues.isNotEmpty() -> "WARN"
            else -> "UP"
        }

        OverviewVO(
            timestamp = System.currentTimeMillis(),
            app = app,
            os = os,
            cpu = cpu,
            memory = memory,
            jvm = jvm,
            disks = disks,
            datasource = datasource,
            redis = redis,
            http = http,
            health = HealthVO(status, issues)
        )
    }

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
