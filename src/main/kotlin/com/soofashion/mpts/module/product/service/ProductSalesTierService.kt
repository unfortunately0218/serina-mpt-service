package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.product.dao.ProductMapper
import com.soofashion.mpts.module.product.dao.ProductSalesTierMapper
import com.soofashion.mpts.module.product.entity.ProductEntity
import com.soofashion.mpts.module.product.entity.ProductSalesTierEntity
import com.soofashion.mpts.module.product.vo.ProductSalesTierVO
import com.soofashion.mpts.module.product.vo.SalesTierCalcVO
import com.soofashion.mpts.module.product.vo.SalesTierStatusVO
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * 商品销售分层
 *
 * 参与范围：只有唯品会首次上架时间（compass_msn_shelf）存在的款才参与计算与打标签；
 * 首次上架不足 14 天的款直接算作「新品」（tier 6）。
 *
 * 标准（一个款可命中多个分层）：
 * - 销量分层（互斥，按门槛从高到低取第一个命中项）：
 *   爆款 日销≥30 或 7 天销量≥150；畅销款 日销≥15 或 7 天≥70；
 *   平销款 日销≥3 或 7 天≥15；动销款 日销≥1 或 7 天≥7；滞销款 7 天销量<7。
 * - 附加分层：
 *   过季下架款 = 商品状态为下架且款季节与当前季节不符；
 *   非应季爆款 = 过季下架款中近 30 天销量≥200；
 *   应季款 = 款季节与当前季节一致。
 *
 * 日销售沿用断货预估口径：近 7 天销量 / 7；销量口径与商品列表展示完全一致（聚水潭 + 唯品会 + 爱库存）。
 */
@Service
class ProductSalesTierService(
    private val productMapper: ProductMapper,
    private val tierMapper: ProductSalesTierMapper,
    private val productSalesStatsService: ProductSalesStatsService,
    private val objectMapper: ObjectMapper
) {

    private val log = LoggerFactory.getLogger(ProductSalesTierService::class.java)

    /**
     * 全量重算并落库，返回各分层命中数量。
     */
    fun calc(): SalesTierCalcVO {
        val started = System.currentTimeMillis()
        val calcAt = LocalDateTime.now()
        val products = productMapper.selectList(
            QueryWrapper<ProductEntity>().select("id", "osn", "status")
        )
        if (products.isEmpty()) {
            return SalesTierCalcVO(calcAt = calcAt, elapsedMs = System.currentTimeMillis() - started)
        }

        val osns = products.map { it.osn }.filter { it.isNotBlank() }.distinct()

        // 销量口径与列表一致：分批取，避免单条 SQL 参数过多
        val salesMap = osns
            .chunked(SALES_QUERY_BATCH)
            .flatMap { batch -> productSalesStatsService.statsByOsn(batch).entries }
            .associate { it.key to it.value }

        // 唯品会首次上架时间：没有记录的款不参与分层计算与打标签
        val firstShelfMap = osns
            .chunked(SALES_QUERY_BATCH)
            .flatMap { batch -> tierMapper.selectFirstShelfDatesByOsns(batch) }
            .filter { it.firstDate != null }
            .associate { it.osn to it.firstDate!! }

        val today = LocalDate.now()
        val currentSeason = currentSeasonChar(today)
        val rows = products.mapNotNull { product ->
            val firstShelf = firstShelfMap[product.osn] ?: return@mapNotNull null
            val sales = salesMap[product.osn]
            val q7 = sales?.quantity7d ?: 0L
            val q30 = sales?.quantity30d ?: 0L
            val daily = BigDecimal(q7).divide(BigDecimal(7), 2, RoundingMode.HALF_UP)
            val season = resolveSeason(product.osn)
            val seasonChar = season.lastOrNull()?.toString().orEmpty()
            // 款号推不出季节时不判定应季/反季，只保留销量分层
            val inSeason = seasonChar.isNotEmpty() && seasonChar == currentSeason
            val offSeason = seasonChar.isNotEmpty() && !inSeason
            val offShelf = product.status == 0

            val tags = buildList {
                if (offShelf && offSeason) add(TAG_OFF_SEASON)
                if (offShelf && offSeason && q30 >= NON_SEASON_HOT_QTY_30D) add(TAG_OFF_SEASON_HOT)
                if (inSeason) add(TAG_IN_SEASON)
            }

            // 首次上架不足 14 天按新品计，不参与销量分层
            val listedDays = ChronoUnit.DAYS.between(firstShelf, today)
            val tier = if (listedDays < NEW_PRODUCT_DAYS) TIER_NEW_PRODUCT else tierOf(daily, q7)

            ProductSalesTierEntity(
                osn = product.osn,
                tier = tier,
                tags = objectMapper.writeValueAsString(tags),
                salesQty7d = q7,
                salesQty30d = q30,
                dailySales = daily,
                season = season,
                calcAt = calcAt
            )
        }

        rows.chunked(UPSERT_BATCH).forEach { batch -> tierMapper.upsertBatch(batch) }
        // 商品已删除或不再参与计算的款不保留分层结果
        val tieredOsns = rows.map { it.osn }
        if (tieredOsns.isNotEmpty()) {
            tierMapper.delete(QueryWrapper<ProductSalesTierEntity>().notIn("osn", tieredOsns))
        }

        val tierCounts = TIER_NAMES.keys.associateWith { tier -> rows.count { it.tier == tier } }
        val tagCounts = listOf(TAG_OFF_SEASON, TAG_OFF_SEASON_HOT, TAG_IN_SEASON).associateWith { tag ->
            rows.count { parseTags(it.tags).contains(tag) }
        }
        val multiTierCount = rows.count { it.tier > 0 && parseTags(it.tags).isNotEmpty() }
        val elapsed = System.currentTimeMillis() - started
        log.info("销售分层计算完成：{} 款，耗时 {} ms", rows.size, elapsed)
        return SalesTierCalcVO(
            total = rows.size,
            tierCounts = tierCounts,
            tagCounts = tagCounts,
            multiTierCount = multiTierCount,
            elapsedMs = elapsed,
            calcAt = calcAt
        )
    }

    /**
     * 上次计算时间与已计算款数（列表工具栏展示）
     */
    fun status(): SalesTierStatusVO = SalesTierStatusVO(
        lastCalcAt = tierMapper.selectLastCalcAt(),
        total = tierMapper.selectTotal()
    )

    /**
     * 按款号批量取分层结果（商品列表展示用）。
     */
    fun mapByOsns(osns: Collection<String>): Map<String, ProductSalesTierVO> {
        val codes = osns.filter { it.isNotBlank() }.distinct()
        if (codes.isEmpty()) return emptyMap()
        val list = codes.chunked(SALES_QUERY_BATCH).flatMap { batch ->
            tierMapper.selectList(QueryWrapper<ProductSalesTierEntity>().`in`("osn", batch))
        }
        return list.associate { it.osn to toVO(it) }
    }

    private fun toVO(entity: ProductSalesTierEntity) = ProductSalesTierVO(
        tier = entity.tier,
        tierName = TIER_NAMES[entity.tier] ?: "",
        tags = parseTags(entity.tags),
        dailySales = entity.dailySales,
        salesQty7d = entity.salesQty7d,
        salesQty30d = entity.salesQty30d,
        calcAt = entity.calcAt
    )

    private fun parseTags(raw: String?): List<String> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text == "[]") return emptyList()
        return runCatching {
            objectMapper.readValue(text, Array<String>::class.java).toList()
        }.getOrElse {
            text.trim('[', ']').split(",").map { it.trim().trim('"') }.filter { it.isNotEmpty() }
        }
    }

    /** 销量分层：按门槛从高到低取第一个命中项 */
    private fun tierOf(daily: BigDecimal, q7: Long): Int = when {
        daily >= DAILY_BLOCKBUSTER || q7 >= QTY7_BLOCKBUSTER -> 1
        daily >= DAILY_HOT || q7 >= QTY7_HOT -> 2
        daily >= DAILY_STEADY || q7 >= QTY7_STEADY -> 3
        daily >= DAILY_MOVING || q7 >= QTY7_MOVING -> 4
        else -> 5
    }

    /** 当前季节：3-5 春，6-8 夏，9-11 秋，12-2 冬 */
    private fun currentSeasonChar(date: LocalDate): String = when (date.monthValue) {
        3, 4, 5 -> "春"
        6, 7, 8 -> "夏"
        9, 10, 11 -> "秋"
        else -> "冬"
    }

    private companion object {
        const val TAG_OFF_SEASON = "过季下架款"
        const val TAG_OFF_SEASON_HOT = "非应季爆款"
        const val TAG_IN_SEASON = "应季款"

        val TIER_NAMES = linkedMapOf(
            1 to "爆款",
            2 to "畅销款",
            3 to "平销款",
            4 to "动销款",
            5 to "滞销款",
            6 to "新品"
        )

        /** 新品：唯品会首次上架时间不足该天数 */
        const val NEW_PRODUCT_DAYS = 14L
        const val TIER_NEW_PRODUCT = 6

        val DAILY_BLOCKBUSTER = BigDecimal("30")
        val DAILY_HOT = BigDecimal("15")
        val DAILY_STEADY = BigDecimal("3")
        val DAILY_MOVING = BigDecimal("1")

        const val QTY7_BLOCKBUSTER = 150L
        const val QTY7_HOT = 70L
        const val QTY7_STEADY = 15L
        const val QTY7_MOVING = 7L

        /** 非应季爆款：过季下架且近 30 天销量≥200 */
        const val NON_SEASON_HOT_QTY_30D = 200L

        const val SALES_QUERY_BATCH = 500
        const val UPSERT_BATCH = 500
    }
}
