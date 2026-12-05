package com.soofashion.mpts.common.mq

import org.slf4j.LoggerFactory
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper

/**
 * 任务队列生产端（Redis List + 延时 ZSET + 死信 List）
 *
 * - 主队列：`mpts:task:queue`，LPUSH 入队、BRPOP 消费，天然先进先出；
 * - 延时队列：`mpts:task:delayed`，ZSET 以「执行时间戳」为分值，由 worker 轮询搬回主队列；
 * - 死信队列：`mpts:task:dead`，多次重试仍失败的任务留档排查。
 *
 * 只做入队，不承载业务状态，业务状态仍写业务表。
 */
@Component
class TaskQueue(
    private val redis: StringRedisTemplate,
    private val objectMapper: ObjectMapper
) {

    private val log = LoggerFactory.getLogger(TaskQueue::class.java)

    companion object {
        const val QUEUE_KEY = "mpts:task:queue"
        const val DELAYED_KEY = "mpts:task:delayed"
        const val DEAD_KEY = "mpts:task:dead"
    }

    /**
     * 投递任务
     *
     * @return true 入队成功；false 表示队列不可用，调用方可自行降级
     */
    fun publish(job: TaskJob): Boolean = try {
        redis.opsForList().leftPush(QUEUE_KEY, encode(job))
        true
    } catch (e: Exception) {
        log.error("任务入队失败：type={} taskId={}", job.jobType, job.taskId, e)
        false
    }

    /** 延时投递（重试退避） */
    fun publishDelayed(job: TaskJob, delayMillis: Long): Boolean = try {
        val score = (System.currentTimeMillis() + delayMillis).toDouble()
        redis.opsForZSet().add(DELAYED_KEY, encode(job), score)
        true
    } catch (e: Exception) {
        log.error("任务延时入队失败：type={} taskId={}", job.jobType, job.taskId, e)
        false
    }

    /** 投递死信 */
    fun publishDead(job: TaskJob): Boolean = try {
        redis.opsForList().leftPush(DEAD_KEY, encode(job))
        true
    } catch (e: Exception) {
        log.error("任务死信入队失败：type={} taskId={}", job.jobType, job.taskId, e)
        false
    }

    /** 队列长度（监控/排查用） */
    fun queueSize(): Long = runCatching { redis.opsForList().size(QUEUE_KEY) ?: 0L }.getOrDefault(0L)

    private fun encode(job: TaskJob): String = objectMapper.writeValueAsString(job)

    fun decode(raw: String?): TaskJob? {
        if (raw.isNullOrBlank()) return null
        return runCatching { objectMapper.readValue(raw, TaskJob::class.java) }.getOrNull()
    }
}
