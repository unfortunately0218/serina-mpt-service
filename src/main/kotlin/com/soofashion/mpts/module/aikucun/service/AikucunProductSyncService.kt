package com.soofashion.mpts.module.aikucun.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.aikucun.client.AikucunClient
import com.soofashion.mpts.module.aikucun.config.AikucunConfigStore
import com.soofashion.mpts.module.aikucun.dao.AikucunProductMapper
import com.soofashion.mpts.module.aikucun.dto.AikucunProductSyncResult
import com.soofashion.mpts.module.aikucun.dto.AikucunProductSyncStatusView
import com.soofashion.mpts.module.aikucun.entity.AikucunProductEntity
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 爱库存平台商品同步（aikucun.item.search）。
 *
 * - 每次同步全量分页拉取商家商品列表，按 itemCode upsert；
 * - 订单同步完成后自动触发，保证已抓取订单的商品资料与平台一致；
 * - 落库表为独立的 aikucun_product，不影响本地商品表 product。
 */
@Service
class AikucunProductSyncService(
    private val client: AikucunClient,
    private val cfg: AikucunConfigStore,
    private val authService: AikucunAuthService,
    private val mapper: AikucunProductMapper,
    private val objectMapper: ObjectMapper,
    txManager: PlatformTransactionManager
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val tx = TransactionTemplate(txManager)
    private val running = AtomicBoolean(false)
    private val lastResultRef = AtomicReference<AikucunProductSyncResult?>(null)

    fun isConfigured(): Boolean = cfg.isConfigured()

    fun isRunning(): Boolean = running.get()

    fun lastResult(): AikucunProductSyncResult? = lastResultRef.get()

    fun status(): AikucunProductSyncStatusView =
        AikucunProductSyncStatusView(running.get(), lastResultRef.get())

    /** 同步商品列表；失败只记录结果，不向调用方抛异常 */
    fun syncNow(source: String): AikucunProductSyncResult {
        val startedAtMs = System.currentTimeMillis()
        val startedAtText = formatEpoch(startedAtMs)
        if (!cfg.isConfigured()) {
            return failure(
                source, startedAtText, startedAtMs, skipped = false,
                message = "爱库存未启用或未配置 AppID/AppSecret"
            )
        }
        if (!running.compareAndSet(false, true)) {
            return failure(
                source, startedAtText, startedAtMs, skipped = true,
                message = "商品同步任务正在执行中"
            )
        }
        return try {
            val fetched = fetchAll()
            val stats = upsert(fetched.products)
            val result = AikucunProductSyncResult(
                success = true,
                skipped = false,
                source = source,
                startedAt = startedAtText,
                finishedAt = formatEpoch(System.currentTimeMillis()),
                durationMs = System.currentTimeMillis() - startedAtMs,
                pages = fetched.pages,
                fetched = fetched.products.size,
                inserted = stats.inserted,
                updated = stats.updated
            )
            lastResultRef.set(result)
            log.info(
                "爱库存商品同步完成[{}] 页={} 拉取={} 新增={} 更新={} 耗时={}ms",
                source, result.pages, result.fetched, result.inserted, result.updated, result.durationMs
            )
            result
        } catch (e: Exception) {
            val msg = e.message ?: e.javaClass.simpleName
            val result = failure(source, startedAtText, startedAtMs, skipped = false, message = msg)
            lastResultRef.set(result)
            log.error("爱库存商品同步失败[{}]：{}", source, msg, e)
            result
        } finally {
            running.set(false)
        }
    }

    private fun fetchAll(): FetchResult {
        val products = ArrayList<AikucunProductEntity>()
        var page = 1
        var pages = 0
        while (page <= MAX_PAGES) {
            val body = linkedMapOf(
                "pageIndex" to page,
                "pageSize" to PAGE_SIZE
            )
            val node = client.jsonPost(INTERFACE_ITEM_SEARCH, body, authService.currentToken())
            val data = node.get("data")
            val list = data?.get("productList")
            val total = data?.get("total")?.asInt() ?: 0
            pages++
            if (list == null || !list.isArray || list.isEmpty) break
            list.forEach { item -> mapProduct(item)?.let(products::add) }
            if (list.size() < PAGE_SIZE || (total > 0 && products.size >= total)) break
            page++
            Thread.sleep(PAGE_INTERVAL_MS)
        }
        return FetchResult(pages, products)
    }

    private fun upsert(products: List<AikucunProductEntity>): UpsertStats {
        if (products.isEmpty()) return UpsertStats()
        var inserted = 0
        var updated = 0
        tx.execute {
            products.chunked(UPSERT_CHUNK).forEach { chunk ->
                val codes = chunk.map { it.itemCode }
                val existing = mapper.selectList(
                    QueryWrapper<AikucunProductEntity>().`in`("item_code", codes)
                ).associateBy { it.itemCode }
                chunk.forEach { product ->
                    val old = existing[product.itemCode]
                    if (old == null) {
                        mapper.insert(product)
                        inserted++
                    } else {
                        product.id = old.id
                        mapper.updateById(product)
                        updated++
                    }
                }
            }
            null
        }
        return UpsertStats(inserted, updated)
    }

    private fun mapProduct(node: JsonNode): AikucunProductEntity? {
        val itemCode = node.text("itemCode") ?: return null
        val mainPics = node.get("mainPics")
        val typeCodes = node.get("productTypeCodes")
        return AikucunProductEntity(
            itemCode = itemCode,
            merStyleNo = node.text("merStyleNo"),
            prodName = node.text("prodName"),
            subName = node.text("subName"),
            brandId = node.text("brandId"),
            brandName = node.text("brandName"),
            categoryCode = node.text("categoryCode"),
            categoryName = node.text("categoryName"),
            firstCategoryName = node.text("firstCategoryName"),
            secondCategoryName = node.text("secondCategoryName"),
            productTypeCodes = if (typeCodes != null && typeCodes.isArray) {
                typeCodes.joinToString(",") { it.asText() }
            } else {
                null
            },
            mainPics = if (mainPics != null && mainPics.isArray) {
                runCatching { objectMapper.writeValueAsString(mainPics) }.getOrNull()
            } else {
                null
            },
            prodUnit = node.text("prodUnit"),
            shelfStatus = node.int("shelfStatus"),
            auditStatus = node.int("auditStatus"),
            auditRemark = node.text("auditRemark"),
            merchantCode = node.text("merchantCode"),
            merchantName = node.text("merchantName"),
            merchantProductNo = node.text("merchantProductNo"),
            isExchangeGoods = node.bool("isExchangeGoods"),
            sevenDayReturnGoods = node.int("sevenDayReturnGoods"),
            platformCreatedTime = parseTime(node.text("createdTime")),
            platformUpdatedTime = parseTime(node.text("updatedTime")),
            rawJson = node.toString(),
            syncTime = LocalDateTime.now()
        )
    }

    private fun failure(
        source: String,
        startedAt: String,
        startedAtMs: Long,
        skipped: Boolean,
        message: String
    ) = AikucunProductSyncResult(
        success = false,
        skipped = skipped,
        source = source,
        startedAt = startedAt,
        finishedAt = formatEpoch(System.currentTimeMillis()),
        durationMs = System.currentTimeMillis() - startedAtMs,
        message = message
    )

    private fun parseTime(raw: String?): LocalDateTime? {
        if (raw.isNullOrBlank()) return null
        val value = raw.trim().replace('T', ' ')
        return runCatching { LocalDateTime.parse(value, FMT) }.getOrNull()
    }

    private fun formatEpoch(ms: Long): String =
        Instant.ofEpochMilli(ms).atZone(ZONE).format(FMT)

    private data class FetchResult(
        val pages: Int,
        val products: List<AikucunProductEntity>
    )

    private data class UpsertStats(
        val inserted: Int = 0,
        val updated: Int = 0
    )

    companion object {
        private const val INTERFACE_ITEM_SEARCH = "aikucun.item.search"
        private const val PAGE_SIZE = 100
        private const val MAX_PAGES = 500
        private const val UPSERT_CHUNK = 500
        private const val PAGE_INTERVAL_MS = 120L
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
