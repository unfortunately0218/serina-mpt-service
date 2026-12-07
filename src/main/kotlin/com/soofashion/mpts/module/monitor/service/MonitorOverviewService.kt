package com.soofashion.mpts.module.monitor.service

import com.soofashion.mpts.module.monitor.vo.DatasourceSummaryVO
import com.soofashion.mpts.module.monitor.vo.DiskVO
import com.soofashion.mpts.module.monitor.vo.HealthVO
import com.soofashion.mpts.module.monitor.vo.OverviewVO
import com.soofashion.mpts.module.monitor.vo.RedisSummaryVO
import jakarta.annotation.PostConstruct
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.EnumMap
import java.util.concurrent.Callable
import java.util.concurrent.Future
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 总览指标组装。
 *
 * 监控端每 5 秒轮询，而总览里有三项采集可能被外部因素拖慢：
 * - 磁盘：Windows 上 `File.listRoots()` / totalSpace 遇到断开的网络驱动器会长时间阻塞；
 * - 数据库：连接池打满时 `SELECT 1` 要等到 connectionTimeout（默认 5s）才返回；
 * - Redis：连接池取连接、命令执行都可能长时间挂住。
 *
 * 策略：三项各自独立缓存，有缓存就立即返回并用后台线程刷新（stale-while-revalidate）；
 * 只有完全没有缓存时才限时等待（1.5 秒）。这样单个慢依赖既不会拖长接口，
 * 也不会让监控页一直转圈，最坏情况只是数据晚几秒更新。
 */
@Service
class MonitorOverviewService(
    private val systemMetricsService: SystemMetricsService,
    private val dataSourceMetricsService: DataSourceMetricsService,
    private val redisMetricsService: RedisMetricsService,
    private val httpMetricsService: HttpMetricsService
) {

    private val log = LoggerFactory.getLogger(MonitorOverviewService::class.java)

    /** 采集线程池：SynchronousQueue 不排队，池满直接沿用缓存 */
    private val executor = ThreadPoolExecutor(
        0, MAX_COLLECT_THREADS, 60L, TimeUnit.SECONDS, SynchronousQueue(),
        { runnable -> Thread(runnable, "monitor-overview").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy()
    )

    private val cacheLock = Any()

    @Volatile
    private var snapshot: OverviewVO? = null

    @Volatile
    private var snapshotAt = 0L

    private var disksCache: List<DiskVO> = emptyList()
    private var disksAt = 0L

    private var datasourceCache: DatasourceSummaryVO? = null
    private var datasourceAt = 0L

    private var redisCache: RedisSummaryVO? = null
    private var redisAt = 0L

    /** 防重复刷新：同一个指标同时只允许一个后台刷新任务 */
    private val refreshing = EnumMap<Metric, AtomicBoolean>(Metric::class.java).apply {
        Metric.entries.forEach { put(it, AtomicBoolean(false)) }
    }

    /** 启动后台预热一次，避免首个访问者承担冷启动（类加载 + 首条连接）开销 */
    @PostConstruct
    fun warmUp() {
        submit {
            runCatching { overview() }
                .onFailure { log.debug("监控总览预热失败：{}", it.message) }
        }
    }

    fun overview(): OverviewVO {
        val now = System.currentTimeMillis()
        snapshot?.let { if (now - snapshotAt < SNAPSHOT_TTL_MS) return it }

        synchronized(this) {
            val current = System.currentTimeMillis()
            snapshot?.let { if (current - snapshotAt < SNAPSHOT_TTL_MS) return it }
            val vo = collect(current)
            snapshot = vo
            snapshotAt = current
            return vo
        }
    }

    private fun collect(now: Long): OverviewVO {
        // 三项慢采集：新鲜就用缓存，过期就"先返回旧值 + 后台刷新"，无缓存才限时等待
        val disks = resolve(
            metric = Metric.DISK,
            now = now,
            ttl = DISK_TTL_MS,
            peek = { cachedDisks().ifEmpty { null } },
            fallback = { emptyList() },
            load = { loadDisks(now) }
        )
        val datasource = resolve(
            metric = Metric.DB,
            now = now,
            ttl = DB_TTL_MS,
            peek = { synchronized(cacheLock) { datasourceCache } },
            fallback = { unavailableDatasource() },
            load = { loadDatasource(now) }
        )
        val redis = resolve(
            metric = Metric.REDIS,
            now = now,
            ttl = REDIS_TTL_MS,
            peek = { synchronized(cacheLock) { redisCache } },
            fallback = { unavailableRedis() },
            load = { loadRedis(now) }
        )

        // JVM / 系统 / HTTP 指标都是本进程内存读取，直接算
        val app = systemMetricsService.appInfo()
        val os = systemMetricsService.osInfo()
        val cpu = systemMetricsService.cpu()
        val memory = systemMetricsService.memory()
        val jvm = systemMetricsService.jvmSummary()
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

        return OverviewVO(
            timestamp = now,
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

    /**
     * 读缓存优先：
     * 1. 缓存新鲜 → 直接返回；
     * 2. 缓存过期 → 立即返回旧值，后台线程刷新；
     * 3. 完全没有缓存 → 限时等待采集结果，超时用兜底值。
     */
    private fun <T> resolve(
        metric: Metric,
        now: Long,
        ttl: Long,
        peek: () -> T?,
        fallback: () -> T,
        load: () -> T
    ): T {
        val cached = peek()
        if (cached != null && isFresh(metric, now, ttl)) return cached

        if (cached != null) {
            refreshInBackground(metric, load)
            return cached
        }

        val future = submit { load() }
        return await(future, COLLECT_TIMEOUT_MS) {
            markAttempt(metric, now)
            fallback()
        }
    }

    private fun <T> refreshInBackground(metric: Metric, load: () -> T) {
        val flag = refreshing[metric] ?: return
        if (!flag.compareAndSet(false, true)) return
        val future = submit {
            try {
                load()
            } finally {
                flag.set(false)
            }
        }
        if (future == null) flag.set(false)
    }

    private fun isFresh(metric: Metric, now: Long, ttl: Long): Boolean = synchronized(cacheLock) {
        val at = when (metric) {
            Metric.DISK -> disksAt
            Metric.DB -> datasourceAt
            Metric.REDIS -> redisAt
        }
        at > 0 && now - at < ttl
    }

    // ===================== 分项采集 =====================

    private fun loadDisks(now: Long): List<DiskVO> {
        synchronized(cacheLock) {
            if (disksAt > 0 && now - disksAt < DISK_TTL_MS) return disksCache
        }
        val fresh = systemMetricsService.disks()
        synchronized(cacheLock) {
            disksCache = fresh
            disksAt = System.currentTimeMillis()
        }
        return fresh
    }

    private fun loadDatasource(now: Long): DatasourceSummaryVO {
        synchronized(cacheLock) {
            datasourceCache?.let { if (datasourceAt > 0 && now - datasourceAt < DB_TTL_MS) return it }
        }
        val fresh = dataSourceMetricsService.summary()
        synchronized(cacheLock) {
            datasourceCache = fresh
            datasourceAt = System.currentTimeMillis()
        }
        return fresh
    }

    private fun loadRedis(now: Long): RedisSummaryVO {
        synchronized(cacheLock) {
            redisCache?.let { if (redisAt > 0 && now - redisAt < REDIS_TTL_MS) return it }
        }
        val fresh = redisMetricsService.summary()
        synchronized(cacheLock) {
            redisCache = fresh
            redisAt = System.currentTimeMillis()
        }
        return fresh
    }

    private fun cachedDisks(): List<DiskVO> = synchronized(cacheLock) { disksCache }

    private fun unavailableDatasource() = DatasourceSummaryVO(
        available = false,
        poolName = null,
        active = null,
        idle = null,
        max = null,
        waiting = null,
        usagePercent = null,
        pingMs = null,
        error = "采集超时"
    )

    private fun unavailableRedis() = RedisSummaryVO(
        available = false,
        usedMemoryHuman = null,
        usedMemory = null,
        maxMemoryHuman = null,
        connectedClients = null,
        opsPerSec = null,
        hitRate = null,
        pingMs = null,
        dbSize = null,
        error = "采集超时"
    )

    /**
     * 采集超时/失败时把缓存时间戳往前推，下一轮直接用缓存，
     * 但保留 [RETRY_BACKOFF_MS] 后重试的机会，不会因为一次卡顿长期拿不到新数据。
     */
    private fun markAttempt(metric: Metric, now: Long) {
        synchronized(cacheLock) {
            when (metric) {
                Metric.DISK -> disksAt = now - DISK_TTL_MS + RETRY_BACKOFF_MS
                Metric.DB -> datasourceAt = now - DB_TTL_MS + RETRY_BACKOFF_MS
                Metric.REDIS -> redisAt = now - REDIS_TTL_MS + RETRY_BACKOFF_MS
            }
        }
    }

    // ===================== 限时执行 =====================

    private fun <T> submit(task: () -> T): Future<T>? = try {
        executor.submit(Callable { task() })
    } catch (e: Exception) {
        log.debug("监控采集线程池已满，本次沿用缓存：{}", e.message)
        null
    }

    private fun <T> await(future: Future<T>?, timeoutMs: Long, fallback: () -> T): T {
        if (future == null) return fallback()
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            future.cancel(true)
            log.warn("监控指标采集超时（>{}ms），本次使用缓存值", timeoutMs)
            fallback()
        } catch (e: Exception) {
            log.warn("监控指标采集失败：{}", e.message ?: e.javaClass.simpleName)
            fallback()
        }
    }

    private enum class Metric { DISK, DB, REDIS }

    private companion object {
        /** 磁盘指标变化慢，缓存 60 秒，避开网络驱动器卡顿 */
        const val DISK_TTL_MS = 60_000L

        /** 数据库/Redis 轻量探测，缓存 5 秒，与前端轮询同频 */
        const val DB_TTL_MS = 5_000L
        const val REDIS_TTL_MS = 5_000L

        /** 单项采集首次等待上限 */
        const val COLLECT_TIMEOUT_MS = 1_500L

        /** 总览快照缓存，吸收多标签页/多人并发 */
        const val SNAPSHOT_TTL_MS = 1_500L

        /** 采集超时后的重试间隔 */
        const val RETRY_BACKOFF_MS = 10_000L

        const val MAX_COLLECT_THREADS = 8
    }
}
