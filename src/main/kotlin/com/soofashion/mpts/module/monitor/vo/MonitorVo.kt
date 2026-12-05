package com.soofashion.mpts.module.monitor.vo

// ==================== 公共信息 ====================

/** 应用运行信息 */
data class AppInfoVO(
    val name: String,
    val version: String,
    val profile: String,
    val port: Int,
    val pid: Long,
    val startTime: String,
    val uptimeSeconds: Long,
    val workingDir: String,
    val javaVersion: String,
    val jvmName: String,
    val jvmVendor: String,
    val jvmArgs: List<String>
)

/** 操作系统信息 */
data class OsInfoVO(
    val name: String,
    val version: String,
    val arch: String,
    val hostname: String,
    val timezone: String,
    val availableProcessors: Int,
    val systemLoadAverage: Double,
    val user: String,
    val encoding: String
)

/** CPU 指标（负载为 0~1，-1 表示当前平台不可用） */
data class CpuVO(
    val systemCpuLoad: Double,
    val processCpuLoad: Double,
    val processCpuTimeMs: Long,
    val cores: Int,
    val systemLoadAverage: Double
)

/** 物理内存与交换区（字节） */
data class MemoryVO(
    val total: Long,
    val free: Long,
    val used: Long,
    val usagePercent: Double,
    val swapTotal: Long,
    val swapFree: Long,
    val swapUsed: Long,
    val virtualMemoryCommitted: Long
)

/** 磁盘分区 */
data class DiskVO(
    val path: String,
    val total: Long,
    val free: Long,
    val usable: Long,
    val used: Long,
    val usagePercent: Double,
    val type: String
)

/** JVM 概要 */
data class JvmSummaryVO(
    val heapUsed: Long,
    val heapCommitted: Long,
    val heapMax: Long,
    val heapUsagePercent: Double,
    val nonHeapUsed: Long,
    val nonHeapCommitted: Long,
    val nonHeapMax: Long,
    val threadCount: Int,
    val peakThreadCount: Int,
    val daemonThreadCount: Int,
    val loadedClassCount: Int,
    val totalLoadedClassCount: Long,
    val unloadedClassCount: Long,
    val gcCount: Long,
    val gcTimeMs: Long,
    val pendingFinalizationCount: Int,
    val uptimeSeconds: Long,
    val startTime: String
)

/** 数据源概要 */
data class DatasourceSummaryVO(
    val available: Boolean,
    val poolName: String?,
    val active: Int?,
    val idle: Int?,
    val max: Int?,
    val waiting: Int?,
    val usagePercent: Double?,
    val pingMs: Long?,
    val error: String? = null
)

/** Redis 概要 */
data class RedisSummaryVO(
    val available: Boolean,
    val usedMemoryHuman: String?,
    val usedMemory: Long?,
    val maxMemoryHuman: String?,
    val connectedClients: Int?,
    val opsPerSec: Long?,
    val hitRate: Double?,
    val pingMs: Long?,
    val dbSize: Long?,
    val error: String? = null
)

/** HTTP 流量概要（不含监控接口自身请求） */
data class HttpSummaryVO(
    val totalRequests: Long,
    val clientErrors: Long,
    val serverErrors: Long,
    val errorRate: Double,
    val inFlight: Int,
    val avgDurationMs: Double,
    val maxDurationMs: Long,
    val qps: Double,
    val requestsPerMinute: Long
)

/** 健康检查 */
data class HealthVO(
    val status: String,
    val issues: List<String>
)

/** 总览 */
data class OverviewVO(
    val timestamp: Long,
    val app: AppInfoVO,
    val os: OsInfoVO,
    val cpu: CpuVO,
    val memory: MemoryVO,
    val jvm: JvmSummaryVO,
    val disks: List<DiskVO>,
    val datasource: DatasourceSummaryVO,
    val redis: RedisSummaryVO,
    val http: HttpSummaryVO,
    val health: HealthVO
)

// ==================== JVM ====================

data class MemoryPoolVO(
    val name: String,
    val type: String,
    val used: Long,
    val committed: Long,
    val max: Long,
    val init: Long,
    val peakUsed: Long,
    val usagePercent: Double
)

data class GcVO(
    val name: String,
    val count: Long,
    val timeMs: Long
)

data class BufferPoolVO(
    val name: String,
    val count: Long,
    val capacity: Long,
    val used: Long,
    val usagePercent: Double
)

data class JvmDetailVO(
    val summary: JvmSummaryVO,
    val memoryPools: List<MemoryPoolVO>,
    val gc: List<GcVO>,
    val bufferPools: List<BufferPoolVO>,
    val runtime: AppInfoVO
)

// ==================== 线程 ====================

data class ThreadSummaryVO(
    val total: Int,
    val peak: Int,
    val daemon: Int,
    val deadlocked: Int
)

data class ThreadStateVO(
    val state: String,
    val count: Int
)

data class ThreadItemVO(
    val id: Long,
    val name: String,
    val state: String,
    val daemon: Boolean,
    val priority: Int,
    val cpuMs: Long,
    val blockedCount: Long,
    val waitedCount: Long,
    val lockName: String?,
    val lockOwnerName: String?,
    val stackTop: String?,
    val stack: List<String>?
)

data class ThreadDetailVO(
    val summary: ThreadSummaryVO,
    val states: List<ThreadStateVO>,
    val threads: List<ThreadItemVO>,
    val deadlocks: List<ThreadItemVO>,
    val timestamp: Long
)

// ==================== HTTP ====================

data class StatusBucketVO(
    val status: String,
    val count: Long
)

data class MethodBucketVO(
    val method: String,
    val count: Long
)

data class EndpointStatVO(
    val path: String,
    val method: String,
    val count: Long,
    val errorCount: Long,
    val avgMs: Double,
    val maxMs: Long,
    val p95Ms: Long,
    val lastMs: Long,
    val lastStatus: Int,
    val lastTime: Long
)

data class RequestRecordVO(
    val time: Long,
    val method: String,
    val path: String,
    val status: Int,
    val durationMs: Long,
    val ip: String,
    val traceId: String
)

data class TimelinePointVO(
    val minute: String,
    val count: Long,
    val errorCount: Long,
    val avgMs: Double
)

data class HttpDetailVO(
    val summary: HttpSummaryVO,
    val statusDistribution: List<StatusBucketVO>,
    val methodDistribution: List<MethodBucketVO>,
    val endpoints: List<EndpointStatVO>,
    val timeline: List<TimelinePointVO>,
    val recent: List<RequestRecordVO>,
    val slowest: List<RequestRecordVO>,
    val startedAt: Long
)

// ==================== 数据源 ====================

data class PoolStatVO(
    val name: String,
    val active: Int,
    val idle: Int,
    val max: Int,
    val minIdle: Int,
    val waiting: Int,
    val usagePercent: Double,
    val created: Long,
    val destroyed: Long,
    val connectCount: Long,
    val connectErrorCount: Long,
    val closeCount: Long,
    val errorCount: Long
)

data class DatabaseInfoVO(
    val product: String,
    val version: String,
    val driver: String,
    val url: String,
    val database: String?,
    val pingMs: Long
)

data class MysqlStatusVO(
    val threadsConnected: Int?,
    val threadsRunning: Int?,
    val questions: Long?,
    val qps: Double?,
    val slowQueries: Long?,
    val uptimeSeconds: Long?,
    val maxUsedConnections: Int?,
    val abortedConnects: Long?,
    val comSelect: Long?,
    val comInsert: Long?,
    val comUpdate: Long?,
    val comDelete: Long?
)

data class TableStatVO(
    val name: String,
    val rows: Long,
    val dataMb: Double,
    val indexMb: Double,
    val totalMb: Double
)

data class LatencyPointVO(
    val time: Long,
    val ms: Long
)

data class DataSourceDetailVO(
    val available: Boolean,
    val error: String?,
    val pool: PoolStatVO?,
    val database: DatabaseInfoVO?,
    val mysql: MysqlStatusVO?,
    val tables: List<TableStatVO>,
    val latencyHistory: List<LatencyPointVO>
)

// ==================== Redis ====================

data class RedisDetailVO(
    val available: Boolean,
    val error: String?,
    val pingMs: Long?,
    val dbSize: Long?,
    val hitRate: Double?,
    val sections: Map<String, Map<String, String>>,
    val latencyHistory: List<LatencyPointVO>
)

/** Redis 单个键的键值对详情 */
data class RedisKeyVO(
    val key: String,
    /** string / hash / list / set / zset / stream / none */
    val type: String,
    /** 剩余过期秒数，-1 表示永不过期，-2 表示键不存在 */
    val ttlSeconds: Long,
    /** 集合类键的元素数量；string 为字符长度 */
    val elements: Long?,
    /** 值内容（集合类按行展开，超长截断） */
    val value: String,
    val truncated: Boolean
)

/** Redis 键值对扫描结果 */
data class RedisKeysVO(
    val dbSize: Long?,
    val pattern: String,
    /** 本次实际扫描到的键数量 */
    val scanned: Int,
    /** 返回的键数量 */
    val matched: Long,
    /** 是否因为达到上限而截断（可缩小 pattern 后再查） */
    val truncated: Boolean,
    val keys: List<RedisKeyVO>,
    val error: String? = null
)

// ==================== 日志 ====================

data class LogFileVO(
    val name: String,
    val size: Long,
    val lastModified: Long
)

data class LogPageVO(
    val basePath: String,
    val file: String?,
    val files: List<LogFileVO>,
    val lines: List<String>,
    val matched: Int,
    val truncated: Boolean,
    val error: String?,
    val missing: Boolean
)

// ==================== 系统 ====================

data class SystemDetailVO(
    val os: OsInfoVO,
    val cpu: CpuVO,
    val memory: MemoryVO,
    val disks: List<DiskVO>,
    val app: AppInfoVO,
    val systemProperties: Map<String, String>,
    val environment: Map<String, String>,
    val jvmFlags: List<String>,
    val classPathEntries: Int,
    val startCommand: String
)
