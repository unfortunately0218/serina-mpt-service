package com.soofashion.mpts.module.monitor.service

import com.soofashion.mpts.module.monitor.vo.AppInfoVO
import com.soofashion.mpts.module.monitor.vo.BufferPoolVO
import com.soofashion.mpts.module.monitor.vo.CpuVO
import com.soofashion.mpts.module.monitor.vo.DiskVO
import com.soofashion.mpts.module.monitor.vo.GcVO
import com.soofashion.mpts.module.monitor.vo.JvmDetailVO
import com.soofashion.mpts.module.monitor.vo.JvmSummaryVO
import com.soofashion.mpts.module.monitor.vo.MemoryPoolVO
import com.soofashion.mpts.module.monitor.vo.MemoryVO
import com.soofashion.mpts.module.monitor.vo.OsInfoVO
import com.soofashion.mpts.module.monitor.vo.SystemDetailVO
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import java.io.File
import java.lang.management.BufferPoolMXBean
import java.lang.management.ClassLoadingMXBean
import java.lang.management.GarbageCollectorMXBean
import java.lang.management.ManagementFactory
import java.lang.management.MemoryPoolMXBean
import java.lang.management.MemoryType
import java.lang.management.ThreadMXBean
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 采集 JVM / 操作系统 / 磁盘等运行指标。
 *
 * 只依赖 JDK 自带的 MXBean，不引入 Actuator 等额外依赖，避免与 Spring Boot 4 的模块拆分冲突。
 */
@Service
class SystemMetricsService(
    @Value("\${spring.application.name:mpts}") private val appName: String,
    @Value("\${app.version:unknown}") private val appVersion: String,
    @Value("\${spring.profiles.active:default}") private val profile: String,
    @Value("\${server.port:8080}") private val serverPort: Int
) {

    private val osBean = ManagementFactory.getOperatingSystemMXBean()
    private val sunOs = osBean as? com.sun.management.OperatingSystemMXBean
    private val runtimeBean = ManagementFactory.getRuntimeMXBean()
    private val memoryBean = ManagementFactory.getMemoryMXBean()
    private val threadBean: ThreadMXBean = ManagementFactory.getThreadMXBean()
    private val classBean: ClassLoadingMXBean = ManagementFactory.getClassLoadingMXBean()

    private val hostname: String = runCatching { InetAddress.getLocalHost().hostName }
        .getOrElse { System.getenv("COMPUTERNAME") ?: System.getenv("HOSTNAME") ?: "unknown" }

    /** 敏感配置项的 key 关键字，命中时值不对外返回 */
    private val sensitiveKey = Regex(
        "(password|passwd|pwd|secret|token|credential|access[_-]?key|private[_-]?key|jwt)",
        RegexOption.IGNORE_CASE
    )

    fun appInfo(): AppInfoVO {
        val startTime = runtimeBean.startTime
        return AppInfoVO(
            name = appName,
            version = appVersion,
            profile = profile,
            port = serverPort,
            pid = ProcessHandle.current().pid(),
            startTime = formatTime(startTime),
            uptimeSeconds = runtimeBean.uptime / 1000,
            workingDir = System.getProperty("user.dir") ?: "",
            javaVersion = System.getProperty("java.version") ?: "",
            jvmName = runtimeBean.vmName,
            jvmVendor = runtimeBean.vmVendor,
            jvmArgs = runtimeBean.inputArguments.toList()
        )
    }

    fun osInfo(): OsInfoVO {
        return OsInfoVO(
            name = osBean.name,
            version = osBean.version,
            arch = osBean.arch,
            hostname = hostname,
            timezone = ZoneId.systemDefault().id,
            availableProcessors = osBean.availableProcessors,
            systemLoadAverage = osBean.systemLoadAverage,
            user = System.getProperty("user.name") ?: "",
            encoding = System.getProperty("file.encoding") ?: ""
        )
    }

    fun cpu(): CpuVO {
        val systemLoad = runCatching { sunOs?.cpuLoad ?: -1.0 }.getOrDefault(-1.0)
        val processLoad = runCatching { sunOs?.processCpuLoad ?: -1.0 }.getOrDefault(-1.0)
        val processCpuTime = runCatching { sunOs?.processCpuTime ?: 0L }.getOrDefault(0L) / 1_000_000
        return CpuVO(
            systemCpuLoad = round(systemLoad),
            processCpuLoad = round(processLoad),
            processCpuTimeMs = processCpuTime,
            cores = osBean.availableProcessors,
            systemLoadAverage = osBean.systemLoadAverage
        )
    }

    fun memory(): MemoryVO {
        val total = runCatching { sunOs?.totalMemorySize ?: 0L }.getOrDefault(0L)
        val free = runCatching { sunOs?.freeMemorySize ?: 0L }.getOrDefault(0L)
        val swapTotal = runCatching { sunOs?.totalSwapSpaceSize ?: 0L }.getOrDefault(0L)
        val swapFree = runCatching { sunOs?.freeSwapSpaceSize ?: 0L }.getOrDefault(0L)
        val committed = runCatching { sunOs?.committedVirtualMemorySize ?: 0L }.getOrDefault(0L)
        val used = (total - free).coerceAtLeast(0)
        return MemoryVO(
            total = total,
            free = free,
            used = used,
            usagePercent = percent(used, total),
            swapTotal = swapTotal,
            swapFree = swapFree,
            swapUsed = (swapTotal - swapFree).coerceAtLeast(0),
            virtualMemoryCommitted = committed
        )
    }

    fun disks(): List<DiskVO> {
        val roots: Array<File> = File.listRoots() ?: return emptyList()
        return roots
            .filter { it.totalSpace > 0 }
            .map { root ->
                val total = root.totalSpace
                val free = root.freeSpace
                val usable = root.usableSpace
                val used = (total - free).coerceAtLeast(0)
                DiskVO(
                    path = root.path,
                    total = total,
                    free = free,
                    usable = usable,
                    used = used,
                    usagePercent = percent(used, total),
                    type = runCatching { Files.getFileStore(root.toPath()).type() }.getOrDefault("")
                )
            }
    }

    fun jvmSummary(): JvmSummaryVO {
        val heap = memoryBean.heapMemoryUsage
        val nonHeap = memoryBean.nonHeapMemoryUsage
        val heapMax = if (heap.max > 0) heap.max else Runtime.getRuntime().maxMemory()
        val gcList = ManagementFactory.getGarbageCollectorMXBeans()
        val gcCount = gcList.sumOf { it.collectionCount.coerceAtLeast(0) }
        val gcTime = gcList.sumOf { it.collectionTime.coerceAtLeast(0) }
        return JvmSummaryVO(
            heapUsed = heap.used,
            heapCommitted = heap.committed,
            heapMax = heapMax,
            heapUsagePercent = percent(heap.used, heapMax),
            nonHeapUsed = nonHeap.used,
            nonHeapCommitted = nonHeap.committed,
            nonHeapMax = nonHeap.max,
            threadCount = threadBean.threadCount,
            peakThreadCount = threadBean.peakThreadCount,
            daemonThreadCount = threadBean.daemonThreadCount,
            loadedClassCount = classBean.loadedClassCount,
            totalLoadedClassCount = classBean.totalLoadedClassCount,
            unloadedClassCount = classBean.unloadedClassCount,
            gcCount = gcCount,
            gcTimeMs = gcTime,
            pendingFinalizationCount = memoryBean.objectPendingFinalizationCount,
            uptimeSeconds = runtimeBean.uptime / 1000,
            startTime = formatTime(runtimeBean.startTime)
        )
    }

    fun jvmDetail(): JvmDetailVO {
        val pools = ManagementFactory.getMemoryPoolMXBeans().map { pool ->
            val usage = pool.usage
            val peak = pool.peakUsage
            val max = usage?.max ?: -1
            MemoryPoolVO(
                name = pool.name,
                type = if (pool.type == MemoryType.HEAP) "HEAP" else "NON_HEAP",
                used = usage?.used ?: 0,
                committed = usage?.committed ?: 0,
                max = max,
                init = usage?.init ?: 0,
                peakUsed = peak?.used ?: 0,
                usagePercent = if (max > 0) percent(usage?.used ?: 0, max) else 0.0
            )
        }
        val gc = ManagementFactory.getGarbageCollectorMXBeans().map {
            GcVO(it.name, it.collectionCount.coerceAtLeast(0), it.collectionTime.coerceAtLeast(0))
        }
        val buffers = ManagementFactory.getPlatformMXBeans(BufferPoolMXBean::class.java).map {
            BufferPoolVO(
                name = it.name,
                count = it.count,
                capacity = it.totalCapacity,
                used = it.memoryUsed,
                usagePercent = percent(it.memoryUsed, it.totalCapacity)
            )
        }
        return JvmDetailVO(
            summary = jvmSummary(),
            memoryPools = pools,
            gc = gc,
            bufferPools = buffers,
            runtime = appInfo()
        )
    }

    fun systemDetail(): SystemDetailVO {
        return SystemDetailVO(
            os = osInfo(),
            cpu = cpu(),
            memory = memory(),
            disks = disks(),
            app = appInfo(),
            systemProperties = maskedProperties(),
            environment = maskedEnvironment(),
            jvmFlags = runtimeBean.inputArguments.toList(),
            classPathEntries = (System.getProperty("java.class.path") ?: "")
                .split(File.pathSeparator)
                .count { it.isNotBlank() },
            startCommand = System.getProperty("sun.java.command") ?: ""
        )
    }

    private fun maskedProperties(): Map<String, String> {
        return System.getProperties().stringPropertyNames()
            .sorted()
            .associateWith { key -> maskValue(key, System.getProperty(key) ?: "") }
    }

    private fun maskedEnvironment(): Map<String, String> {
        return System.getenv().entries
            .sortedBy { it.key }
            .associate { (key, value) -> key to maskValue(key, value) }
    }

    private fun maskValue(key: String, value: String): String {
        if (sensitiveKey.containsMatchIn(key)) return "******"
        // 兜底处理值里出现的 password/pwd 参数
        return value.replace(
            Regex("(?i)((?:password|pwd)=)[^&;\\s]*"),
            "$1******"
        )
    }

    private fun percent(used: Long, total: Long): Double {
        if (total <= 0) return 0.0
        return round(used.toDouble() / total * 100.0)
    }

    private fun round(value: Double): Double {
        if (value.isNaN() || value.isInfinite()) return -1.0
        return String.format(Locale.ROOT, "%.2f", value).toDouble()
    }

    private fun formatTime(epochMs: Long): String {
        return TIME_FORMAT.format(
            LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMs), ZoneId.systemDefault())
        )
    }

    companion object {
        private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    }
}
