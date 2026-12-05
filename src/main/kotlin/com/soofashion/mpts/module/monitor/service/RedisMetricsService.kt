package com.soofashion.mpts.module.monitor.service

import com.soofashion.mpts.module.monitor.vo.LatencyPointVO
import com.soofashion.mpts.module.monitor.vo.RedisDetailVO
import com.soofashion.mpts.module.monitor.vo.RedisKeyVO
import com.soofashion.mpts.module.monitor.vo.RedisKeysVO
import com.soofashion.mpts.module.monitor.vo.RedisSummaryVO
import org.slf4j.LoggerFactory
import org.springframework.data.redis.connection.RedisConnection
import org.springframework.data.redis.core.RedisCallback
import org.springframework.data.redis.core.RedisTemplate
import org.springframework.data.redis.core.ScanOptions
import org.springframework.data.redis.serializer.JdkSerializationRedisSerializer
import org.springframework.stereotype.Service
import java.nio.charset.StandardCharsets
import java.util.Properties

/**
 * Redis 运行状态：内存、连接、命中率、每秒命令数与延迟趋势。
 */
@Service
class RedisMetricsService(
    private val redisTemplate: RedisTemplate<String, Any>
) {

    private val log = LoggerFactory.getLogger(RedisMetricsService::class.java)
    private val lock = Any()
    private val latencyHistory = ArrayDeque<LatencyPointVO>()
    /** 与 RedisConfig 保持一致，用于还原 JDK 序列化的值 */
    private val valueSerializer = JdkSerializationRedisSerializer()

    /** 单键值文本上限 */
    private val MAX_VALUE_LENGTH = 4000

    /** 集合类键展开的元素数量上限 */
    private val MAX_ELEMENTS = 100

    private data class RedisRaw(
        val sections: Map<String, Map<String, String>>,
        val dbSize: Long,
        val pingMs: Long
    )

    private val sectionsOfInterest = listOf("server", "clients", "memory", "stats", "keyspace")

    fun summary(): RedisSummaryVO {
        return try {
            val raw = load()
            val memory = raw.sections["memory"] ?: emptyMap()
            val stats = raw.sections["stats"] ?: emptyMap()
            val clients = raw.sections["clients"] ?: emptyMap()
            RedisSummaryVO(
                available = true,
                usedMemoryHuman = memory["used_memory_human"],
                usedMemory = memory["used_memory"]?.toLongOrNull(),
                maxMemoryHuman = memory["maxmemory_human"],
                connectedClients = clients["connected_clients"]?.toIntOrNull(),
                opsPerSec = stats["instantaneous_ops_per_sec"]?.toLongOrNull(),
                hitRate = hitRate(stats),
                pingMs = raw.pingMs,
                dbSize = raw.dbSize,
                error = null
            )
        } catch (e: Exception) {
            RedisSummaryVO(false, null, null, null, null, null, null, null, null, e.message ?: "Redis 不可用")
        }
    }

    fun detail(): RedisDetailVO {
        return try {
            val raw = load()
            synchronized(lock) {
                latencyHistory.addLast(LatencyPointVO(System.currentTimeMillis(), raw.pingMs))
                while (latencyHistory.size > 120) latencyHistory.removeFirst()
            }
            RedisDetailVO(
                available = true,
                error = null,
                pingMs = raw.pingMs,
                dbSize = raw.dbSize,
                hitRate = hitRate(raw.sections["stats"] ?: emptyMap()),
                sections = raw.sections,
                latencyHistory = synchronized(lock) { latencyHistory.toList() }
            )
        } catch (e: Exception) {
            log.warn("读取 Redis 状态失败: {}", e.message)
            RedisDetailVO(
                available = false,
                error = e.message ?: "Redis 不可用",
                pingMs = null,
                dbSize = null,
                hitRate = null,
                sections = emptyMap(),
                latencyHistory = synchronized(lock) { latencyHistory.toList() }
            )
        }
    }

    /**
     * 扫描并展示键值对详情。
     *
     * 用 SCAN 游标遍历（不使用 KEYS，避免阻塞），单次最多返回 [limit] 个键；
     * 值统一转成可读文本，集合类按键/索引展开，超长内容做截断标记。
     */
    fun keys(patternRaw: String?, limitRaw: Int): RedisKeysVO {
        val pattern = patternRaw?.trim()?.ifBlank { null } ?: "*"
        val limit = limitRaw.coerceIn(1, 1000)
        return try {
            redisTemplate.execute(object : RedisCallback<RedisKeysVO> {
                override fun doInRedis(connection: RedisConnection): RedisKeysVO {
                    val dbSize = runCatching { connection.serverCommands().dbSize() }.getOrNull()
                    val options = ScanOptions.scanOptions().match(pattern).count(200).build()
                    val items = ArrayList<RedisKeyVO>()
                    var scanned = 0
                    var truncated = false
                    connection.keyCommands().scan(options).use { cursor ->
                        while (cursor.hasNext()) {
                            if (items.size >= limit) {
                                truncated = true
                                break
                            }
                            val keyBytes = cursor.next()
                            scanned++
                            items.add(describe(connection, keyBytes))
                        }
                    }
                    return RedisKeysVO(
                        dbSize = dbSize,
                        pattern = pattern,
                        scanned = scanned,
                        matched = items.size.toLong(),
                        truncated = truncated,
                        keys = items
                    )
                }
            }) ?: throw IllegalStateException("Redis 未返回数据")
        } catch (e: Exception) {
            log.warn("读取 Redis 键值对失败: {}", e.message)
            RedisKeysVO(
                dbSize = null,
                pattern = pattern,
                scanned = 0,
                matched = 0,
                truncated = false,
                keys = emptyList(),
                error = e.message ?: "Redis 不可用"
            )
        }
    }

    /** 读取单个键的类型、TTL 与值 */
    private fun describe(connection: RedisConnection, keyBytes: ByteArray): RedisKeyVO {
        val key = decodeText(keyBytes)
        val type = runCatching { connection.keyCommands().type(keyBytes)?.code() }.getOrNull() ?: "none"
        val ttl = runCatching { connection.keyCommands().ttl(keyBytes) }.getOrNull() ?: -2L
        var truncated = false
        var elements: Long? = null
        val text = when (type) {
            "string" -> {
                val raw = runCatching { connection.stringCommands().get(keyBytes) }.getOrNull()
                val value = decodeValue(raw)
                elements = value.length.toLong()
                truncateText(value).also { truncated = value.length > MAX_VALUE_LENGTH }
            }

            "hash" -> {
                val map = runCatching { connection.hashCommands().hGetAll(keyBytes) }.getOrNull().orEmpty()
                elements = map.size.toLong()
                truncated = map.size > MAX_ELEMENTS
                map.entries.take(MAX_ELEMENTS)
                    .joinToString("\n") { (f, v) ->
                        "${decodeText(f)} = ${truncateText(decodeValue(v), 200)}"
                    }
            }

            "list" -> {
                elements = runCatching { connection.listCommands().lLen(keyBytes) }.getOrNull()
                val values = runCatching {
                    connection.listCommands().lRange(keyBytes, 0, (MAX_ELEMENTS - 1).toLong())
                }.getOrNull().orEmpty()
                truncated = (elements ?: 0) > MAX_ELEMENTS
                values.mapIndexed { index, bytes -> "[$index] ${truncateText(decodeValue(bytes), 200)}" }
                    .joinToString("\n")
            }

            "set" -> {
                val members = runCatching { connection.setCommands().sMembers(keyBytes) }.getOrNull().orEmpty()
                elements = members.size.toLong()
                truncated = members.size > MAX_ELEMENTS
                members.take(MAX_ELEMENTS)
                    .joinToString("\n") { truncateText(decodeValue(it), 200) }
            }

            "zset" -> {
                val tuples = runCatching {
                    connection.zSetCommands().zRangeWithScores(keyBytes, 0, (MAX_ELEMENTS - 1).toLong())
                }.getOrNull().orEmpty()
                elements = runCatching { connection.zSetCommands().zCard(keyBytes) }.getOrNull()
                truncated = (elements ?: 0) > MAX_ELEMENTS
                tuples.joinToString("\n") { "${decodeValue(it.value)} (score ${it.score})" }
            }

            else -> ""
        }
        return RedisKeyVO(
            key = key,
            type = type,
            ttlSeconds = ttl,
            elements = elements,
            value = text,
            truncated = truncated
        )
    }

    private fun decodeText(bytes: ByteArray?): String {
        if (bytes == null) return ""
        return String(bytes, StandardCharsets.UTF_8)
    }

    /** 值可能是 JDK 序列化对象，也可能是普通字符串，先按 JDK 反序列化，失败再按 UTF-8 文本 */
    private fun decodeValue(bytes: ByteArray?): String {
        if (bytes == null) return ""
        val deserialized = runCatching { valueSerializer.deserialize(bytes) }.getOrNull()
        return deserialized?.toString() ?: decodeText(bytes)
    }

    private fun truncateText(text: String, max: Int = MAX_VALUE_LENGTH): String {
        return if (text.length <= max) text else text.take(max) + "…(已截断)"
    }

    private fun load(): RedisRaw {
        val raw = redisTemplate.execute(object : RedisCallback<RedisRaw> {
            override fun doInRedis(connection: RedisConnection): RedisRaw {
                val start = System.nanoTime()
                val dbSize = connection.serverCommands().dbSize() ?: 0L
                val pingMs = (System.nanoTime() - start) / 1_000_000
                val sections = sectionsOfInterest.associateWith { section ->
                    toMap(connection.serverCommands().info(section))
                }
                return RedisRaw(sections, dbSize, pingMs)
            }
        }) ?: throw IllegalStateException("Redis 未返回数据")
        return raw
    }

    private fun toMap(properties: Properties?): Map<String, String> {
        if (properties == null) return emptyMap()
        return properties.stringPropertyNames()
            .sorted()
            .associateWith { properties.getProperty(it) ?: "" }
    }

    private fun hitRate(stats: Map<String, String>): Double? {
        val hits = stats["keyspace_hits"]?.toLongOrNull() ?: return null
        val misses = stats["keyspace_misses"]?.toLongOrNull() ?: return null
        val total = hits + misses
        if (total <= 0) return 0.0
        return String.format("%.2f", hits.toDouble() / total * 100.0).toDouble()
    }
}
