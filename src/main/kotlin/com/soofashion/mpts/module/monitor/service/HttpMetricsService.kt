package com.soofashion.mpts.module.monitor.service

import com.soofashion.mpts.module.monitor.vo.EndpointStatVO
import com.soofashion.mpts.module.monitor.vo.HttpDetailVO
import com.soofashion.mpts.module.monitor.vo.HttpSummaryVO
import com.soofashion.mpts.module.monitor.vo.MethodBucketVO
import com.soofashion.mpts.module.monitor.vo.RequestRecordVO
import com.soofashion.mpts.module.monitor.vo.StatusBucketVO
import com.soofashion.mpts.module.monitor.vo.TimelinePointVO
import org.springframework.stereotype.Service
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicInteger

/**
 * 进程内 HTTP 流量统计。
 *
 * 数据只保存在内存中，重启即清零，不落库、不影响业务表；监控接口自身的请求不计入统计，
 * 避免页面轮询把 QPS 抬成假数据。
 */
@Service
class HttpMetricsService {

    private data class EndpointAgg(val method: String, val path: String) {
        var count: Long = 0
        var errorCount: Long = 0
        var totalMs: Long = 0
        var maxMs: Long = 0
        var lastMs: Long = 0
        var lastStatus: Int = 0
        var lastTime: Long = 0
        val durations = ArrayDeque<Long>()
    }

    private data class MinuteAgg(var count: Long = 0, var errorCount: Long = 0, var totalMs: Long = 0)

    private val inFlight = AtomicInteger(0)
    private val lock = Any()

    private var totalRequests: Long = 0
    private var clientErrors: Long = 0
    private var serverErrors: Long = 0
    private var totalDurationMs: Long = 0
    private var maxDurationMs: Long = 0

    private val statusCounts = HashMap<Int, Long>()
    private val methodCounts = HashMap<String, Long>()
    private val endpoints = HashMap<String, EndpointAgg>()
    private val recent = ArrayDeque<RequestRecordVO>()
    private val slowest = ArrayList<RequestRecordVO>()
    private val minuteBuckets = HashMap<Long, MinuteAgg>()
    private val secondBuckets = HashMap<Long, Long>()

    private val startedAt = System.currentTimeMillis()

    fun begin() {
        inFlight.incrementAndGet()
    }

    fun end() {
        inFlight.decrementAndGet()
    }

    fun record(
        method: String,
        path: String,
        status: Int,
        durationMs: Long,
        ip: String,
        traceId: String
    ) {
        // 监控页自身的轮询请求不统计，避免自噪音
        if (path.startsWith("/api/monitor")) return

        val now = System.currentTimeMillis()
        val normalized = normalize(path)
        val record = RequestRecordVO(
            time = now,
            method = method.uppercase(),
            path = path,
            status = status,
            durationMs = durationMs,
            ip = ip,
            traceId = traceId
        )

        synchronized(lock) {
            totalRequests++
            totalDurationMs += durationMs
            if (durationMs > maxDurationMs) maxDurationMs = durationMs
            if (status >= 500) serverErrors++
            if (status in 400..499) clientErrors++
            statusCounts[status] = (statusCounts[status] ?: 0) + 1
            methodCounts[record.method] = (methodCounts[record.method] ?: 0) + 1

            val key = "${record.method} $normalized"
            var endpoint = endpoints[key]
            if (endpoint == null) {
                if (endpoints.size >= 400) {
                    endpoints.minByOrNull { it.value.count }?.let { endpoints.remove(it.key) }
                }
                endpoint = EndpointAgg(record.method, normalized)
                endpoints[key] = endpoint
            }
            endpoint.count++
            if (status >= 500) endpoint.errorCount++
            endpoint.totalMs += durationMs
            if (durationMs > endpoint.maxMs) endpoint.maxMs = durationMs
            endpoint.lastMs = durationMs
            endpoint.lastStatus = status
            endpoint.lastTime = now
            endpoint.durations.addLast(durationMs)
            while (endpoint.durations.size > 256) endpoint.durations.removeFirst()

            recent.addFirst(record)
            while (recent.size > 200) recent.removeLast()

            slowest.add(record)
            slowest.sortByDescending { it.durationMs }
            while (slowest.size > 20) slowest.removeAt(slowest.lastIndex)

            val minuteKey = now / 60_000
            val minute = minuteBuckets.getOrPut(minuteKey) { MinuteAgg() }
            minute.count++
            if (status >= 500) minute.errorCount++
            minute.totalMs += durationMs
            if (minuteBuckets.size > 70) {
                minuteBuckets.keys.filter { it < minuteKey - 62 }.forEach { minuteBuckets.remove(it) }
            }

            val secondKey = now / 1_000
            secondBuckets[secondKey] = (secondBuckets[secondKey] ?: 0) + 1
            if (secondBuckets.size > 130) {
                secondBuckets.keys.filter { it < secondKey - 120 }.forEach { secondBuckets.remove(it) }
            }
        }
    }

    fun summary(): HttpSummaryVO {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            val windowStart = now / 1_000 - 59
            val windowCount = secondBuckets.entries.filter { it.key >= windowStart }.sumOf { it.value }
            val qps = windowCount / 60.0
            val currentMinute = minuteBuckets[now / 60_000]?.count ?: 0
            return HttpSummaryVO(
                totalRequests = totalRequests,
                clientErrors = clientErrors,
                serverErrors = serverErrors,
                errorRate = if (totalRequests > 0) round(serverErrors.toDouble() / totalRequests * 100.0) else 0.0,
                inFlight = inFlight.get(),
                avgDurationMs = if (totalRequests > 0) round(totalDurationMs.toDouble() / totalRequests) else 0.0,
                maxDurationMs = maxDurationMs,
                qps = round(qps),
                requestsPerMinute = currentMinute
            )
        }
    }

    fun detail(topEndpoints: Int = 30): HttpDetailVO {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            val timeline = ArrayList<TimelinePointVO>(60)
            val currentMinute = now / 60_000
            for (i in 59 downTo 0) {
                val key = currentMinute - i
                val agg = minuteBuckets[key] ?: MinuteAgg()
                timeline.add(
                    TimelinePointVO(
                        minute = TIME_FORMAT.format(
                            Instant.ofEpochMilli(key * 60_000)
                                .atZone(ZoneId.systemDefault())
                                .toLocalDateTime()
                        ),
                        count = agg.count,
                        errorCount = agg.errorCount,
                        avgMs = if (agg.count > 0) round(agg.totalMs.toDouble() / agg.count) else 0.0
                    )
                )
            }

            val statusDistribution = listOf(
                "1xx" to statusCounts.entries.filter { it.key in 100..199 }.sumOf { it.value },
                "2xx" to statusCounts.entries.filter { it.key in 200..299 }.sumOf { it.value },
                "3xx" to statusCounts.entries.filter { it.key in 300..399 }.sumOf { it.value },
                "4xx" to statusCounts.entries.filter { it.key in 400..499 }.sumOf { it.value },
                "5xx" to statusCounts.entries.filter { it.key >= 500 }.sumOf { it.value }
            ).filter { it.second > 0 }.map { StatusBucketVO(it.first, it.second) }

            val endpointList = endpoints.values
                .sortedByDescending { it.count }
                .take(topEndpoints.coerceIn(1, 100))
                .map { agg ->
                    EndpointStatVO(
                        path = agg.path,
                        method = agg.method,
                        count = agg.count,
                        errorCount = agg.errorCount,
                        avgMs = if (agg.count > 0) round(agg.totalMs.toDouble() / agg.count) else 0.0,
                        maxMs = agg.maxMs,
                        p95Ms = percentile(agg.durations, 0.95),
                        lastMs = agg.lastMs,
                        lastStatus = agg.lastStatus,
                        lastTime = agg.lastTime
                    )
                }

            return HttpDetailVO(
                summary = summary(),
                statusDistribution = statusDistribution,
                methodDistribution = methodCounts.entries
                    .sortedByDescending { it.value }
                    .map { MethodBucketVO(it.key, it.value) },
                endpoints = endpointList,
                timeline = timeline,
                recent = recent.toList(),
                slowest = slowest.toList(),
                startedAt = startedAt
            )
        }
    }

    private fun percentile(values: ArrayDeque<Long>, p: Double): Long {
        if (values.isEmpty()) return 0
        val sorted = values.sorted()
        val index = (kotlin.math.ceil(sorted.size * p).toInt() - 1).coerceIn(0, sorted.lastIndex)
        return sorted[index]
    }

    private fun normalize(path: String): String {
        var normalized = path.replace(Regex("/\\d+(?=/|$)"), "/{id}")
        normalized = normalized.replace(Regex("/[0-9a-fA-F]{16,}(?=/|$)"), "/{hash}")
        return normalized
    }

    private fun round(value: Double): Double {
        return String.format("%.2f", value).toDouble()
    }

    companion object {
        private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    }
}
