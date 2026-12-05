package com.soofashion.mpts.module.monitor.service

import com.soofashion.mpts.module.monitor.vo.ThreadDetailVO
import com.soofashion.mpts.module.monitor.vo.ThreadItemVO
import com.soofashion.mpts.module.monitor.vo.ThreadStateVO
import com.soofashion.mpts.module.monitor.vo.ThreadSummaryVO
import org.springframework.stereotype.Service
import java.lang.management.ManagementFactory
import java.lang.management.ThreadInfo
import java.lang.management.ThreadMXBean

/**
 * 线程快照：线程状态分布、CPU 占用排序、死锁检测。
 */
@Service
class ThreadMetricsService {

    private val threadBean: ThreadMXBean = ManagementFactory.getThreadMXBean()

    init {
        runCatching {
            if (threadBean.isThreadCpuTimeSupported && !threadBean.isThreadCpuTimeEnabled) {
                threadBean.setThreadCpuTimeEnabled(true)
            }
        }
    }

    fun detail(limit: Int = 200): ThreadDetailVO {
        val ids = threadBean.allThreadIds
        val infos = runCatching { threadBean.getThreadInfo(ids, 8) }.getOrNull() ?: emptyArray()
        val stateCounts = linkedMapOf<String, Int>()
        val items = ArrayList<ThreadItemVO>(infos.size)

        infos.filterNotNull().forEach { info ->
            val state = info.threadState?.name ?: "UNKNOWN"
            stateCounts[state] = (stateCounts[state] ?: 0) + 1
            items.add(toItem(info, includeStack = false))
        }

        items.sortWith(compareByDescending<ThreadItemVO> { it.cpuMs }.thenBy { it.id })

        val deadlockedIds = runCatching { threadBean.findDeadlockedThreads() }.getOrNull()
        val deadlocks = if (deadlockedIds != null && deadlockedIds.isNotEmpty()) {
            val deadlockInfos = runCatching { threadBean.getThreadInfo(deadlockedIds, 12) }.getOrNull()
                ?: emptyArray()
            deadlockInfos.filterNotNull().map { toItem(it, includeStack = true) }
        } else {
            emptyList()
        }

        return ThreadDetailVO(
            summary = ThreadSummaryVO(
                total = threadBean.threadCount,
                peak = threadBean.peakThreadCount,
                daemon = threadBean.daemonThreadCount,
                deadlocked = deadlocks.size
            ),
            states = stateCounts.entries
                .sortedByDescending { it.value }
                .map { ThreadStateVO(it.key, it.value) },
            threads = items.take(limit.coerceIn(1, 500)),
            deadlocks = deadlocks,
            timestamp = System.currentTimeMillis()
        )
    }

    private fun toItem(info: ThreadInfo, includeStack: Boolean): ThreadItemVO {
        val cpuNanos = runCatching { threadBean.getThreadCpuTime(info.threadId) }.getOrDefault(-1L)
        val cpuMs = if (cpuNanos > 0) cpuNanos / 1_000_000 else 0
        return ThreadItemVO(
            id = info.threadId,
            name = info.threadName ?: "",
            state = info.threadState?.name ?: "UNKNOWN",
            daemon = info.isDaemon,
            priority = info.priority,
            cpuMs = cpuMs,
            blockedCount = info.blockedCount.coerceAtLeast(0),
            waitedCount = info.waitedCount.coerceAtLeast(0),
            lockName = info.lockName,
            lockOwnerName = info.lockOwnerName,
            stackTop = info.stackTrace.firstOrNull()?.toString(),
            stack = if (includeStack) info.stackTrace.take(12).map { it.toString() } else null
        )
    }
}
