package com.soofashion.mpts.common.mq

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.SmartLifecycle
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import java.util.concurrent.TimeUnit

/**
 * 任务队列消费端
 *
 * 固定数量的常驻工作线程阻塞拉取主队列任务，按类型分发给 [TaskJobHandler]：
 * - 单个任务内的重活（大文件解析、汇总重建、图片回填）全部在 worker 线程内完成，HTTP 线程立即返回；
 * - 处理器抛异常时按退避延时重投，超过上限进入死信队列，不再阻塞队列。
 *
 * 队列不可用时（Redis 异常）worker 只记录日志并继续重试，不影响应用启动与其他接口。
 */
@Component
class TaskQueueWorker(
    private val redis: StringRedisTemplate,
    private val taskQueue: TaskQueue,
    handlers: List<TaskJobHandler>,
    private val startupHooks: List<TaskQueueStartupHook>,
    @Value("\${mq.task.workers:2}") private val workerCount: Int
) : SmartLifecycle {

    private val log = LoggerFactory.getLogger(TaskQueueWorker::class.java)

    private val handlerMap: Map<String, TaskJobHandler> = buildMap {
        handlers.forEach { handler ->
            handler.jobTypes().forEach { type -> put(type, handler) }
        }
    }

    @Volatile
    private var running = false

    private val threads = mutableListOf<Thread>()

    companion object {
        /** 最多重试次数（含首次执行） */
        private const val MAX_ATTEMPTS = 3
        private const val RETRY_DELAY_MILLIS = 30_000L
        /** 阻塞出队超时必须小于 spring.data.redis.timeout（2000ms），否则空队列时会持续报命令超时 */
        private const val POP_TIMEOUT_SECONDS = 1L
        private const val DELAY_POLL_MILLIS = 3_000L
    }

    override fun start() {
        if (running) return
        running = true
        startupHooks.forEach { hook ->
            runCatching { hook.onBeforeWorkerStart() }
                .onFailure { log.warn("任务队列启动钩子执行失败", it) }
        }
        log.info("任务队列 worker 启动，消费者数量：{}，已注册任务类型：{}", workerCount, handlerMap.keys)
        repeat(workerCount.coerceAtLeast(1)) { index ->
            threads += daemon("mq-task-worker-$index") { consumeLoop() }
        }
        threads += daemon("mq-task-delay-poller") { delayLoop() }
    }

    override fun stop() {
        running = false
        threads.forEach { runCatching { it.interrupt() } }
        threads.clear()
    }

    override fun isRunning(): Boolean = running

    override fun getPhase(): Int = Int.MAX_VALUE - 100

    // ====================== 消费循环 ======================

    private fun consumeLoop() {
        while (running) {
            val raw = try {
                redis.opsForList().rightPop(TaskQueue.QUEUE_KEY, POP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            } catch (e: Exception) {
                if (!running) return
                log.warn("任务队列拉取失败，{}ms 后重试：{}", 3_000, e.message)
                sleepQuietly(3_000)
                continue
            }
            if (raw.isNullOrBlank()) continue
            dispatch(raw)
        }
    }

    private fun dispatch(raw: String) {
        val job = taskQueue.decode(raw) ?: run {
            log.warn("任务消息解析失败，已丢弃：{}", raw.take(200))
            return
        }
        val handler = handlerMap[job.jobType] ?: run {
            log.warn("未注册的任务类型，已丢弃：{}", job.jobType)
            return
        }
        val started = System.currentTimeMillis()
        try {
            handler.handle(job)
            log.info("任务执行完成：type={} taskId={} 耗时 {}ms", job.jobType, job.taskId, System.currentTimeMillis() - started)
        } catch (e: Exception) {
            val attempt = job.attempt + 1
            if (attempt < MAX_ATTEMPTS) {
                val delay = RETRY_DELAY_MILLIS * attempt
                log.warn(
                    "任务执行失败，{}ms 后第 {} 次重试：type={} taskId={} 原因：{}",
                    delay, attempt, job.jobType, job.taskId, e.message
                )
                taskQueue.publishDelayed(job.copy(attempt = attempt), delay)
            } else {
                log.error("任务重试 {} 次仍失败，转入死信：type={} taskId={}", attempt, job.jobType, job.taskId, e)
                taskQueue.publishDead(job.copy(attempt = attempt))
            }
        }
    }

    // ====================== 延时队列 ======================

    private fun delayLoop() {
        while (running) {
            sleepQuietly(DELAY_POLL_MILLIS)
            if (!running) return
            try {
                val now = System.currentTimeMillis().toDouble()
                val due = redis.opsForZSet()
                    .rangeByScore(TaskQueue.DELAYED_KEY, 0.0, now, 0, 20)
                    .orEmpty()
                due.forEach { member ->
                    if ((redis.opsForZSet().remove(TaskQueue.DELAYED_KEY, member) ?: 0) > 0) {
                        redis.opsForList().leftPush(TaskQueue.QUEUE_KEY, member)
                    }
                }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            } catch (e: Exception) {
                if (!running) return
                log.warn("延时任务搬运失败：{}", e.message)
            }
        }
    }

    private fun daemon(name: String, body: () -> Unit): Thread =
        Thread(body, name).apply {
            isDaemon = true
            start()
        }

    private fun sleepQuietly(millis: Long) {
        try {
            Thread.sleep(millis)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
}
