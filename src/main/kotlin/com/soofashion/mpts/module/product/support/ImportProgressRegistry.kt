package com.soofashion.mpts.module.product.support

import org.springframework.stereotype.Component
import java.util.concurrent.ConcurrentHashMap

/**
 * 导入任务实时进度（当前实例内存，供前端轮询展示）。
 * 进度不落库：任务状态仍以 import_task 为准，重启后丢失进度不影响任务状态。
 */
@Component
class ImportProgressRegistry {

    data class Progress(
        val percent: Int,
        val message: String,
        val updatedAt: Long = System.currentTimeMillis()
    )

    private val progressMap = ConcurrentHashMap<Long, Progress>()

    fun start(taskId: Long) {
        progressMap[taskId] = Progress(0, "等待执行")
    }

    fun update(taskId: Long, percent: Int, message: String) {
        progressMap[taskId] = Progress(percent.coerceIn(0, 100), message)
    }

    fun get(taskId: Long): Progress? = progressMap[taskId]

    /** 清理超过 6 小时的旧进度，避免长期运行内存累积 */
    fun clearExpired() {
        val deadline = System.currentTimeMillis() - 6 * 60 * 60 * 1000L
        progressMap.entries.removeIf { it.value.updatedAt < deadline }
    }
}
