package com.soofashion.mpts.module.aikucun.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.aikucun.client.AikucunClient
import com.soofashion.mpts.module.aikucun.config.AikucunConfigStore
import com.soofashion.mpts.module.aikucun.dao.AikucunOrderItemMapper
import com.soofashion.mpts.module.aikucun.dao.AikucunOrderMapper
import com.soofashion.mpts.module.aikucun.dto.AikucunOrderSyncResult
import com.soofashion.mpts.module.aikucun.dto.AikucunOrderSyncStatusView
import com.soofashion.mpts.module.aikucun.dto.AikucunOrderSyncTriggerResult
import com.soofashion.mpts.module.aikucun.entity.AikucunOrderEntity
import com.soofashion.mpts.module.aikucun.entity.AikucunOrderItemEntity
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.env.Environment
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.core.script.DefaultRedisScript
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 爱库存订单同步。
 *
 * - 首次（Redis 无游标）：按截单时间回拉最近 30 天；
 * - 之后：从 Redis 游标（上次同步开始时间）按更新时间增量拉取，每 10 分钟一次；
 * - 单次请求时间跨度 ≤ 1 天，超过自动拆窗，逐页顺序拉取（平台要求只能顺序翻页）；
 * - 新订单插入、已存在订单覆盖更新，商品明细按订单整体替换；
 * - 游标只在整次同步成功后推进，失败可从旧游标重试，不会漏单。
 */
@Service
class AikucunOrderSyncService(
    private val client: AikucunClient,
    private val authService: AikucunAuthService,
    private val cfg: AikucunConfigStore,
    private val orderMapper: AikucunOrderMapper,
    private val itemMapper: AikucunOrderItemMapper,
    private val productSyncService: AikucunProductSyncService,
    private val stringRedisTemplate: StringRedisTemplate,
    private val objectMapper: ObjectMapper,
    private val environment: Environment,
    @Qualifier("aikucunOrderSyncExecutor") private val syncExecutor: Executor,
    txManager: PlatformTransactionManager
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val tx = TransactionTemplate(txManager)
    private val running = AtomicBoolean(false)
    private val lastResultRef = AtomicReference<AikucunOrderSyncResult?>(null)

    private val unlockScript = DefaultRedisScript<Long>().apply {
        setScriptText(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end"
        )
        resultType = Long::class.java
    }

    /** dev/prod 共用同一 Redis db，游标按环境 + 数据库名隔离，避免互相推进 */
    private val dbName: String by lazy {
        environment.getProperty("spring.datasource.url", "")
            .substringAfterLast('/')
            .substringBefore('?')
            .ifBlank { "default" }
    }

    fun isConfigured(): Boolean = cfg.isConfigured()

    fun cursorKey(): String = "$CURSOR_PREFIX:${cfg.env().lowercase()}:$dbName"

    private fun lockKey(): String = "$LOCK_PREFIX:${cfg.env().lowercase()}:$dbName"

    fun isRunning(): Boolean = running.get()

    fun lastResult(): AikucunOrderSyncResult? = lastResultRef.get()

    fun status(): AikucunOrderSyncStatusView {
        val cursor = stringRedisTemplate.opsForValue().get(cursorKey())?.toLongOrNull()
        return AikucunOrderSyncStatusView(
            running = running.get(),
            lastSyncTime = cursor,
            lastSyncText = cursor?.let { formatEpoch(it) },
            cursorKey = cursorKey(),
            lastResult = lastResultRef.get()
        )
    }

    /** 异步触发一次同步；同一进程内串行执行 */
    fun trigger(source: String): AikucunOrderSyncTriggerResult {
        if (!cfg.isConfigured()) {
            return AikucunOrderSyncTriggerResult(false, "爱库存未启用或未配置 AppID/AppSecret")
        }
        if (!running.compareAndSet(false, true)) {
            return AikucunOrderSyncTriggerResult(false, "同步任务正在执行中")
        }
        return try {
            syncExecutor.execute {
                try {
                    doSync(source)
                } finally {
                    running.set(false)
                }
            }
            AikucunOrderSyncTriggerResult(true, "同步任务已启动")
        } catch (e: Exception) {
            running.set(false)
            log.error("爱库存订单同步任务启动失败", e)
            AikucunOrderSyncTriggerResult(false, "同步任务启动失败：${e.message}")
        }
    }

    private fun doSync(source: String) {
        val token = UUID.randomUUID().toString()
        val locked = stringRedisTemplate.opsForValue()
            .setIfAbsent(lockKey(), token, Duration.ofHours(2)) == true
        if (!locked) {
            log.info("爱库存订单同步跳过：其他实例正在同步（{}）", lockKey())
            return
        }
        try {
            syncInternal(source)
        } finally {
            runCatching { stringRedisTemplate.execute(unlockScript, listOf(lockKey()), token) }
        }
    }

    private fun syncInternal(source: String) {
        val startedAtMs = System.currentTimeMillis()
        val startedAtText = formatEpoch(startedAtMs)
        val cursorRaw = stringRedisTemplate.opsForValue().get(cursorKey())?.toLongOrNull()
        val mode = if (cursorRaw == null) MODE_INITIAL else MODE_INCREMENTAL
        val queryType = if (cursorRaw == null) "0" else "1"
        var windowStart = when {
            cursorRaw == null -> startedAtMs - INITIAL_MILLIS
            cursorRaw >= startedAtMs -> startedAtMs - FALLBACK_MILLIS
            else -> cursorRaw
        }
        val stats = WindowStats()
        var windows = 0

        try {
            while (windowStart < startedAtMs) {
                val windowEnd = minOf(windowStart + WINDOW_MILLIS, startedAtMs)
                val realEnd = if (windowEnd <= windowStart) windowStart + 1000 else windowEnd
                val one = pullWindow(windowStart, realEnd, queryType)
                stats.pages += one.pages
                stats.fetched += one.fetched
                stats.inserted += one.inserted
                stats.updated += one.updated
                windows++
                log.info(
                    "爱库存订单同步[{}] 窗口#{} {}~{} 拉取={} 新增={} 更新={}",
                    mode, windows, formatEpoch(windowStart), formatEpoch(realEnd),
                    one.fetched, one.inserted, one.updated
                )
                windowStart = realEnd
            }

            // 游标记录本次同步开始时间：拉取期间发生的更新会在下一轮被重新覆盖
            stringRedisTemplate.opsForValue().set(cursorKey(), startedAtMs.toString())

            // 订单落库后同步平台商品列表（商品失败不影响订单同步结果）
            syncProductCatalog(source)

            val result = AikucunOrderSyncResult(
                success = true,
                mode = mode,
                source = source,
                startedAt = startedAtText,
                finishedAt = formatEpoch(System.currentTimeMillis()),
                durationMs = System.currentTimeMillis() - startedAtMs,
                windows = windows,
                pages = stats.pages,
                fetched = stats.fetched,
                inserted = stats.inserted,
                updated = stats.updated
            )
            lastResultRef.set(result)
            log.info(
                "爱库存订单同步完成[{}] 窗口={} 页={} 拉取={} 新增={} 更新={} 耗时={}ms",
                mode, windows, stats.pages, stats.fetched, stats.inserted, stats.updated, result.durationMs
            )
        } catch (e: Exception) {
            val msg = e.message ?: e.javaClass.simpleName
            lastResultRef.set(
                AikucunOrderSyncResult(
                    success = false,
                    mode = mode,
                    source = source,
                    startedAt = startedAtText,
                    finishedAt = formatEpoch(System.currentTimeMillis()),
                    durationMs = System.currentTimeMillis() - startedAtMs,
                    windows = windows,
                    pages = stats.pages,
                    fetched = stats.fetched,
                    inserted = stats.inserted,
                    updated = stats.updated,
                    message = msg
                )
            )
            log.error("爱库存订单同步失败[{}]：{}", mode, msg, e)
        }
    }

    private fun syncProductCatalog(source: String) {
        val result = productSyncService.syncNow("order-$source")
        when {
            result.success -> log.info(
                "爱库存商品同步完成[order-{}] 页={} 拉取={} 新增={} 更新={}",
                source, result.pages, result.fetched, result.inserted, result.updated
            )
            result.skipped -> log.debug("爱库存商品同步跳过[order-{}]：{}", source, result.message)
            else -> log.warn("爱库存商品同步失败[order-{}]：{}", source, result.message)
        }
    }

    private fun pullWindow(startMs: Long, endMs: Long, queryType: String): WindowStats {
        val stats = WindowStats()
        var pageNo = 1
        while (pageNo <= MAX_PAGES_PER_WINDOW) {
            val body = linkedMapOf(
                "startDate" to formatEpoch(startMs),
                "endDate" to formatEpoch(endMs),
                "status" to "4",
                "queryType" to queryType,
                "pageNo" to pageNo.toString(),
                "pageSize" to PAGE_SIZE
            )
            val node = client.jsonPost(INTERFACE_ORDER_LIST, body, authService.currentToken())
            val data = node.get("data")
            val list = data?.get("orderList")
            if (list != null && list.isArray && list.size() > 0) {
                val persisted = persistOrders(list)
                stats.fetched += list.size()
                stats.inserted += persisted.inserted
                stats.updated += persisted.updated
                stats.pages++
            }

            val hasNext = data?.get("hasNext")?.let {
                if (it.isBoolean) it.asBoolean() else it.asText().equals("true", true)
            } ?: false
            val totalPage = data?.get("totalPage")?.asInt() ?: 0
            if (!hasNext || (totalPage > 0 && pageNo >= totalPage)) break
            pageNo++
            Thread.sleep(PAGE_INTERVAL_MS)
        }
        return stats
    }

    private fun persistOrders(nodes: JsonNode): PersistStats {
        val orders = ArrayList<AikucunOrderEntity>()
        val items = ArrayList<AikucunOrderItemEntity>()
        nodes.forEachIndexed { _, node ->
            val orderNo = node.text("orderNo")
            if (orderNo.isNullOrBlank()) return@forEachIndexed
            orders += mapOrder(node, orderNo)
            val goods = node.get("goodsList")
            if (goods != null && goods.isArray) {
                goods.forEachIndexed { itemIdx, goodsNode ->
                    items += mapItem(orderNo, goodsNode, itemIdx)
                }
            }
        }
        if (orders.isEmpty()) return PersistStats()

        val orderNos = orders.map { it.orderNo }.distinct()
        val existing = orderMapper.selectList(
            QueryWrapper<AikucunOrderEntity>().`in`("order_no", orderNos)
        ).associateBy { it.orderNo }

        var inserted = 0
        var updated = 0
        tx.execute {
            orders.forEach { order ->
                val old = existing[order.orderNo]
                if (old == null) {
                    orderMapper.insert(order)
                    inserted++
                } else {
                    order.id = old.id
                    orderMapper.updateById(order)
                    updated++
                }
            }
            itemMapper.delete(QueryWrapper<AikucunOrderItemEntity>().`in`("order_no", orderNos))
            items.forEach { itemMapper.insert(it) }
            null
        }
        return PersistStats(inserted, updated)
    }

    private fun mapOrder(node: JsonNode, orderNo: String): AikucunOrderEntity {
        val receiver = node.get("receiverInfo")
        return AikucunOrderEntity(
            orderNo = orderNo,
            outOrderNo = node.text("outOrderNo"),
            orderSource = node.text("orderSource"),
            orderChannel = node.text("orderChannel"),
            status = node.int("status") ?: 0,
            saleType = node.text("saleType"),
            num = node.int("num") ?: 0,
            completed = node.bool("completed") ?: false,
            distributionOrder = node.bool("distributionOrder"),
            activityId = node.text("activityId"),
            activityName = node.text("activityName"),
            buyerId = node.text("buyerId"),
            distributionId = node.text("distributionId"),
            settlementPrice = node.decimal("settlementPrice"),
            settlementPriceAftProm = node.decimal("settlementPriceAftProm"),
            realPayAmount = node.decimal("realPayAmount"),
            freightPrice = node.decimal("freightPrice"),
            requireMemo = node.text("requireMemo"),
            merchantRemark = node.text("merchantRemark"),
            orderCreateTime = parseTime(node.text("createTime")),
            paymentTime = parseTime(node.text("paymentTime")),
            cutoffTime = parseTime(node.text("cutoffTime")),
            completeTime = parseTime(node.text("completeTime")),
            platformUpdateTime = parseTime(node.text("updateTime")),
            lastedDeliverTime = parseTime(node.text("lastedDeliverTime")),
            appointmentDeliverTime = parseTime(node.text("appointmentDeliverTime")),
            receiverProvince = receiver.text("receiverProvince"),
            receiverCity = receiver.text("receiverCity"),
            receiverDistrict = receiver.text("receiverDistrict"),
            receiverDetailAddress = receiver.text("receiverDetailAddress"),
            receiverDetailAddressMask = receiver.text("receiverDetailAddressMask"),
            receiverName = receiver.text("receiverName"),
            receiverNameMask = receiver.text("receiverNameMask"),
            receiverMobile = receiver.text("receiverMobile"),
            receiverMobileMask = receiver.text("receiverMobileMask"),
            encryptFlag = receiver.bool("encryptFlag") ?: false,
            transferOrder = node.int("transferOrder"),
            syncTime = LocalDateTime.now()
        )
    }

    private fun mapItem(orderNo: String, node: JsonNode, index: Int): AikucunOrderItemEntity {
        val firstImage = node.text("goodsImage")
            ?.split(',')
            ?.map { it.trim() }
            ?.firstOrNull { it.isNotEmpty() }
        val tags = node.get("productTags")
        return AikucunOrderItemEntity(
            orderNo = orderNo,
            skuOrderNo = node.text("skuOrderNo") ?: "$orderNo-$index",
            skuOrderStatus = node.int("skuOrderStatus"),
            cancelReason = node.text("cancelReason"),
            goodsName = node.text("goodsName"),
            barcode = node.text("barcode"),
            skuId = node.text("skuId"),
            merchantSkuCode = node.text("merchantSkuCode"),
            modelNo = node.text("modelNo"),
            merStyleNo = node.text("merStyleNo"),
            styleNo = node.text("styleNo"),
            itemCode = node.text("itemCode"),
            goodsSpec = node.text("goodsSpec"),
            brandId = node.text("brandId"),
            brandName = node.text("brandName"),
            settlementPrice = node.decimal("settlementPrice"),
            settlementPriceAftProm = node.decimal("settlementPriceAftProm"),
            sendPrice = node.decimal("sendPrice"),
            salePrice2b = node.decimal("salePrice2b"),
            realPayAmount = node.decimal("realPayAmount"),
            refundAmount = node.decimal("refundAmount"),
            skuNum = node.int("skuNum") ?: 0,
            sentNum = node.int("sentNum") ?: 0,
            needSendNum = node.int("needSendNum") ?: 0,
            cancelNum = node.int("cancelNum") ?: 0,
            onAfterSaleNum = node.int("onAfterSaleNum") ?: 0,
            isFreeGift = node.int("isFreeGift"),
            goodsImage = firstImage,
            productTags = if (tags != null && tags.isArray) tags.joinToString(",") { it.asText() } else null,
            logisticsJson = jsonOf(node.get("goodsLogisticsInfos")),
            discountJson = jsonOf(node.get("discountDetails"))
        )
    }

    private fun jsonOf(node: JsonNode?): String? {
        if (node == null || node.isNull) return null
        return runCatching { objectMapper.writeValueAsString(node) }.getOrNull()
    }

    private fun parseTime(raw: String?): LocalDateTime? {
        if (raw.isNullOrBlank()) return null
        val v = raw.trim().replace('T', ' ')
        return runCatching { LocalDateTime.parse(v, FMT) }.getOrNull()
    }

    private fun formatEpoch(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZONE).format(FMT)

    private data class WindowStats(
        var pages: Int = 0,
        var fetched: Int = 0,
        var inserted: Int = 0,
        var updated: Int = 0
    )

    private data class PersistStats(val inserted: Int = 0, val updated: Int = 0)

    companion object {
        private const val INTERFACE_ORDER_LIST = "aikucun.delivery.trade.order.list.v2"
        private const val CURSOR_PREFIX = "aikucun:order:last_sync_time"
        private const val LOCK_PREFIX = "aikucun:order:sync:lock"
        private const val MODE_INITIAL = "INITIAL"
        private const val MODE_INCREMENTAL = "INCREMENTAL"
        private const val PAGE_SIZE = "50"
        private const val MAX_PAGES_PER_WINDOW = 5000
        private const val PAGE_INTERVAL_MS = 120L
        private const val FALLBACK_MILLIS = 10 * 60 * 1000L
        private val INITIAL_MILLIS = Duration.ofDays(30).toMillis()
        private val WINDOW_MILLIS = Duration.ofDays(1).toMillis()
        private val ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
        private val FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    }
}

private fun JsonNode?.text(field: String): String? =
    this?.get(field)?.takeIf { !it.isNull }?.asText()?.trim()?.takeIf { it.isNotEmpty() }

private fun JsonNode?.int(field: String): Int? =
    this?.get(field)?.takeIf { !it.isNull }?.asInt()

private fun JsonNode?.bool(field: String): Boolean? {
    val node = this?.get(field)?.takeIf { !it.isNull } ?: return null
    if (node.isBoolean) return node.asBoolean()
    return when (node.asText().trim().lowercase()) {
        "true", "1" -> true
        "false", "0" -> false
        else -> null
    }
}

private fun JsonNode?.decimal(field: String): BigDecimal? =
    this?.get(field)?.takeIf { !it.isNull }?.asText()?.toBigDecimalOrNull()
