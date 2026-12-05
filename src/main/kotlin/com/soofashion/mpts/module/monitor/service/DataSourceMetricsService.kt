package com.soofashion.mpts.module.monitor.service

import com.alibaba.druid.pool.DruidDataSource
import com.soofashion.mpts.module.monitor.vo.DataSourceDetailVO
import com.soofashion.mpts.module.monitor.vo.DatabaseInfoVO
import com.soofashion.mpts.module.monitor.vo.DatasourceSummaryVO
import com.soofashion.mpts.module.monitor.vo.LatencyPointVO
import com.soofashion.mpts.module.monitor.vo.MysqlStatusVO
import com.soofashion.mpts.module.monitor.vo.PoolStatVO
import com.soofashion.mpts.module.monitor.vo.TableStatVO
import com.zaxxer.hikari.HikariDataSource
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import javax.sql.DataSource

/**
 * 数据源监控：连接池水位、数据库连通性、MySQL 全局状态与表空间。
 */
@Service
class DataSourceMetricsService(
    private val dataSource: DataSource,
    private val jdbcTemplate: JdbcTemplate
) {

    private val log = LoggerFactory.getLogger(DataSourceMetricsService::class.java)
    private val lock = Any()
    private val latencyHistory = ArrayDeque<LatencyPointVO>()

    private var lastQuestions: Long? = null
    private var lastQuestionsAt: Long = 0
    private var lastQps: Double? = null

    private var mysqlCache: MysqlStatusVO? = null
    private var mysqlCacheAt: Long = 0

    private var tableCache: List<TableStatVO> = emptyList()
    private var tableCacheAt: Long = 0

    private val databaseMeta: Array<String> by lazy {
        runCatching {
            dataSource.connection.use { connection ->
                val meta = connection.metaData
                arrayOf(
                    meta.databaseProductName ?: "",
                    meta.databaseProductVersion ?: "",
                    meta.driverName ?: "",
                    meta.url ?: ""
                )
            }
        }.getOrElse { arrayOf("", "", "", "") }
    }

    private val databaseName: String? by lazy {
        runCatching { jdbcTemplate.queryForObject("SELECT database()", String::class.java) }.getOrNull()
    }

    fun summary(): DatasourceSummaryVO {
        return try {
            val pool = poolStat()
            val pingMs = ping()
            DatasourceSummaryVO(
                available = pingMs != null,
                poolName = pool?.name,
                active = pool?.active,
                idle = pool?.idle,
                max = pool?.max,
                waiting = pool?.waiting,
                usagePercent = pool?.usagePercent,
                pingMs = pingMs,
                error = if (pingMs == null) "数据库连接不可用" else null
            )
        } catch (e: Exception) {
            DatasourceSummaryVO(
                available = false,
                poolName = null,
                active = null,
                idle = null,
                max = null,
                waiting = null,
                usagePercent = null,
                pingMs = null,
                error = e.message ?: "数据源信息获取失败"
            )
        }
    }

    fun detail(): DataSourceDetailVO {
        val pool = runCatching { poolStat() }.onFailure {
            log.warn("读取连接池状态失败: {}", it.message)
        }.getOrNull()

        val pingMs = ping()
        if (pingMs != null) {
            synchronized(lock) {
                latencyHistory.addLast(LatencyPointVO(System.currentTimeMillis(), pingMs))
                while (latencyHistory.size > 120) latencyHistory.removeFirst()
            }
        }

        val database = if (pingMs != null) {
            DatabaseInfoVO(
                product = databaseMeta[0],
                version = databaseMeta[1],
                driver = databaseMeta[2],
                url = maskUrl(databaseMeta[3]),
                database = databaseName,
                pingMs = pingMs
            )
        } else {
            null
        }

        val mysql = mysqlStatus()
        val tables = tableStats()
        val history = synchronized(lock) { latencyHistory.toList() }

        return DataSourceDetailVO(
            available = pingMs != null,
            error = if (pingMs == null) "数据库连接不可用" else null,
            pool = pool,
            database = database,
            mysql = mysql,
            tables = tables,
            latencyHistory = history
        )
    }

    private fun poolStat(): PoolStatVO? {
        return when (val ds = dataSource) {
            is DruidDataSource -> {
                val active = ds.activeCount
                val max = ds.maxActive
                PoolStatVO(
                    name = ds.name?.takeIf { it.isNotBlank() } ?: "DruidDataSource",
                    active = active,
                    idle = ds.poolingCount,
                    max = max,
                    minIdle = ds.minIdle,
                    waiting = ds.waitThreadCount,
                    usagePercent = if (max > 0) round(active.toDouble() / max * 100.0) else 0.0,
                    created = ds.createCount,
                    destroyed = ds.destroyCount,
                    connectCount = ds.connectCount,
                    connectErrorCount = ds.connectErrorCount,
                    closeCount = ds.closeCount,
                    errorCount = ds.errorCount
                )
            }

            is HikariDataSource -> {
                val mx = runCatching { ds.hikariPoolMXBean }.getOrNull()
                val active = mx?.activeConnections ?: 0
                val max = ds.maximumPoolSize
                PoolStatVO(
                    name = ds.poolName ?: "HikariCP",
                    active = active,
                    idle = mx?.idleConnections ?: 0,
                    max = max,
                    minIdle = ds.minimumIdle,
                    waiting = mx?.threadsAwaitingConnection ?: 0,
                    usagePercent = if (max > 0) round(active.toDouble() / max * 100.0) else 0.0,
                    created = mx?.totalConnections?.toLong() ?: 0,
                    destroyed = 0,
                    connectCount = 0,
                    connectErrorCount = 0,
                    closeCount = 0,
                    errorCount = 0
                )
            }

            else -> null
        }
    }

    private fun ping(): Long? {
        val start = System.nanoTime()
        return runCatching {
            jdbcTemplate.queryForObject("SELECT 1", Int::class.java)
            (System.nanoTime() - start) / 1_000_000
        }.getOrNull()
    }

    private fun mysqlStatus(): MysqlStatusVO? {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            // qps 为空说明还没有第二次采样，不能直接复用缓存，否则 5 秒轮询会一直命中首次的空值
            if (mysqlCache?.qps != null && now - mysqlCacheAt < 10_000) return mysqlCache
        }

        val result = runCatching {
            val rows = jdbcTemplate.queryForList("SHOW GLOBAL STATUS")
            val map = rows.associate { row ->
                val key = (row["Variable_name"] ?: row.values.firstOrNull()).toString()
                val value = (row["Value"] ?: row.values.lastOrNull()).toString()
                key to value
            }

            val questions = map["Questions"]?.toLongOrNull()
            var qps: Double? = null
            if (questions != null) {
                synchronized(lock) {
                    val previous = lastQuestions
                    if (previous != null && now > lastQuestionsAt) {
                        val delta = (questions - previous).coerceAtLeast(0)
                        qps = round(delta.toDouble() / ((now - lastQuestionsAt) / 1000.0))
                        lastQps = qps
                    } else {
                        qps = lastQps
                    }
                    lastQuestions = questions
                    lastQuestionsAt = now
                }
            }

            MysqlStatusVO(
                threadsConnected = map["Threads_connected"]?.toIntOrNull(),
                threadsRunning = map["Threads_running"]?.toIntOrNull(),
                questions = questions,
                qps = qps,
                slowQueries = map["Slow_queries"]?.toLongOrNull(),
                uptimeSeconds = map["Uptime"]?.toLongOrNull(),
                maxUsedConnections = map["Max_used_connections"]?.toIntOrNull(),
                abortedConnects = map["Aborted_connects"]?.toLongOrNull(),
                comSelect = map["Com_select"]?.toLongOrNull(),
                comInsert = map["Com_insert"]?.toLongOrNull(),
                comUpdate = map["Com_update"]?.toLongOrNull(),
                comDelete = map["Com_delete"]?.toLongOrNull()
            )
        }.onFailure { log.warn("读取 MySQL 状态失败: {}", it.message) }.getOrNull()

        synchronized(lock) {
            mysqlCache = result
            mysqlCacheAt = now
        }
        return result
    }

    private fun tableStats(): List<TableStatVO> {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            if (tableCache.isNotEmpty() && now - tableCacheAt < 60_000) return tableCache
        }

        val result = runCatching {
            jdbcTemplate.queryForList(
                """
                SELECT table_name AS table_name,
                       table_rows AS table_rows,
                       ROUND(data_length / 1024 / 1024, 2) AS data_mb,
                       ROUND(index_length / 1024 / 1024, 2) AS index_mb,
                       ROUND((data_length + index_length) / 1024 / 1024, 2) AS total_mb
                FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE'
                ORDER BY (data_length + index_length) DESC
                LIMIT 12
                """.trimIndent()
            ).map { row ->
                TableStatVO(
                    name = valueOf(row, "table_name") ?: "",
                    rows = valueOf(row, "table_rows")?.toLongOrNull() ?: 0,
                    dataMb = valueOf(row, "data_mb")?.toDoubleOrNull() ?: 0.0,
                    indexMb = valueOf(row, "index_mb")?.toDoubleOrNull() ?: 0.0,
                    totalMb = valueOf(row, "total_mb")?.toDoubleOrNull() ?: 0.0
                )
            }
        }.onFailure { log.warn("读取表空间失败: {}", it.message) }.getOrDefault(emptyList())

        synchronized(lock) {
            tableCache = result
            tableCacheAt = now
        }
        return result
    }

    private fun valueOf(row: Map<String, Any?>, name: String): String? {
        row[name]?.let { return it.toString() }
        val key = row.keys.firstOrNull { it.equals(name, ignoreCase = true) } ?: return null
        return row[key]?.toString()
    }

    private fun maskUrl(url: String): String {
        return url.replace(Regex("(?i)((?:password|pwd)=)[^&;]*"), "$1******")
    }

    private fun round(value: Double): Double {
        return String.format("%.2f", value).toDouble()
    }
}
