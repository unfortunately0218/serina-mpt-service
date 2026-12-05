package com.soofashion.mpts.module.compass.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.compass.dao.CompassMonitorBatchMapper
import com.soofashion.mpts.module.compass.dao.CompassMonitorBatchStyleMapper
import com.soofashion.mpts.module.compass.dao.CompassMonitorStyleMapper
import com.soofashion.mpts.module.compass.dao.CompassMonitorStyleTagMapper
import com.soofashion.mpts.module.compass.dao.CompassSkuSalesMapper
import com.soofashion.mpts.module.compass.dto.MonitorBatchDetailView
import com.soofashion.mpts.module.compass.dto.MonitorBatchPayload
import com.soofashion.mpts.module.compass.dto.MonitorExportFile
import com.soofashion.mpts.module.compass.dto.MonitorMsnAggregateRow
import com.soofashion.mpts.module.compass.dto.MonitorMsnView
import com.soofashion.mpts.module.compass.dto.MonitorStyleAggregateRow
import com.soofashion.mpts.module.compass.dto.MonitorStyleCodeResolveResult
import com.soofashion.mpts.module.compass.dto.MonitorStyleOptionView
import com.soofashion.mpts.module.compass.dto.MonitorStyleResolvedCode
import com.soofashion.mpts.module.compass.dto.MonitorStyleSummaryView
import com.soofashion.mpts.module.compass.dto.MonitorStyleView
import com.soofashion.mpts.module.compass.dto.MonitorTagPayload
import com.soofashion.mpts.module.compass.entity.CompassMonitorBatchEntity
import com.soofashion.mpts.module.compass.entity.CompassMonitorBatchStyleEntity
import com.soofashion.mpts.module.compass.entity.CompassMonitorStyleEntity
import com.soofashion.mpts.module.compass.entity.CompassMonitorStyleTagEntity
import com.soofashion.mpts.module.compass.entity.CompassSkuSalesEntity
import com.soofashion.mpts.module.inventory.service.StockAvailabilityService
import org.apache.poi.ss.usermodel.BorderStyle
import org.apache.poi.ss.usermodel.CellStyle
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.HorizontalAlignment
import org.apache.poi.ss.usermodel.IndexedColors
import org.apache.poi.ss.usermodel.VerticalAlignment
import org.apache.poi.ss.util.CellRangeAddress
import org.apache.poi.xssf.usermodel.XSSFCellStyle
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * 罗盘款式批量监控。
 *
 * 批次从起始日期起持续监控选中的款式，直到手动停止；品类均值按「三级分类名称」分组；
 * 阈值仅用于生成自动标签，手动标签单独存储且重算时保留。
 */
@Service
class CompassMonitorService(
    private val batchMapper: CompassMonitorBatchMapper,
    private val selectionMapper: CompassMonitorBatchStyleMapper,
    private val styleMapper: CompassMonitorStyleMapper,
    private val tagMapper: CompassMonitorStyleTagMapper,
    private val salesMapper: CompassSkuSalesMapper,
    private val stockAvailabilityService: StockAvailabilityService
) {
    private val log = LoggerFactory.getLogger(CompassMonitorService::class.java)

    companion object {
        /** 商详UV 达到该值才评估转化率，避免小样本误判 */
        private const val MIN_DETAIL_UV = 30L

        /** 商详转化率低于 1%（百分比）判定为转化偏低 */
        private val LOW_CONVERSION_RATE = BigDecimal.ONE

        /** 可售天数超过 60 天视为库存偏高 */
        private val HIGH_STOCK_DAYS = BigDecimal("60")

        /** 批次列表统计库存时使用的默认预警天数 */
        private const val DEFAULT_WARN_DAYS = 14

        /** 重点关注：首次上架满 30 天（含）且日均销量低于滞销阈值 */
        private const val LONG_LISTED_DAYS = 30L

        /** 重点关注：首次上架 14 天内（含）且日均销量达到热销阈值 */
        private const val NEW_LISTED_DAYS = 14L

        private const val FOCUS_LONG_SLOW = "长期滞销"
        private const val FOCUS_NEW_FAST = "新品启动快"

        private val STOCK_STATUSES =
            setOf("OUT_OF_STOCK", "LOW_STOCK", "NORMAL", "NO_SALES", "NO_STOCK")

        private val EXPORT_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        private val DETAIL_HEADERS = listOf(
            "款号", "代表货号", "款式名称", "三级分类", "货号数", "数据天数",
            "曝光UV", "日均曝光", "商详UV", "点击率(%)", "商详转化率(%)",
            "收藏人数", "加购UV", "收藏加购", "日均收藏加购", "曝光倍率", "收藏加购倍率",
            "销量", "销售额", "日均销量", "箱库存", "云仓库存", "总可售", "可售天数",
            "库存状态", "自动标签", "手动标签", "优化建议"
        )
    }

    fun pageBatches(pageNum: Long, pageSize: Long, keyword: String?): Page<CompassMonitorBatchEntity> {
        val wrapper = QueryWrapper<CompassMonitorBatchEntity>()
        if (!keyword.isNullOrBlank()) {
            wrapper.like("name", keyword.trim())
        }
        wrapper.orderByDesc("id")
        val page = batchMapper.selectPage(Page(pageNum, pageSize), wrapper)
        val batchIds = page.records.mapNotNull { it.id }
        if (batchIds.isNotEmpty()) {
            val counts = selectionMapper.countByBatchIds(batchIds).associate { it.batchId to it.cnt }
            val msnCounts = selectionMapper.countMsnByBatchIds(batchIds)
                .associate { it.batchId to it.cnt }
            page.records.forEach {
                it.selectedCount = counts[it.id] ?: 0
                it.selectedMsnCount = msnCounts[it.id] ?: 0
            }
            fillBatchStats(page.records)
        }
        return page
    }

    /** 批次列表运营关注：建议优化 / 即将缺货 / 已断货 / 重点关注款数。 */
    private fun fillBatchStats(batches: List<CompassMonitorBatchEntity>) {
        val batchIds = batches.mapNotNull { it.id }
        if (batchIds.isEmpty()) return
        val styles = styleMapper.selectList(
            QueryWrapper<CompassMonitorStyleEntity>().`in`("batch_id", batchIds)
        )
        val stylesByBatch = styles.groupBy { it.batchId }
        val stockByOsn = stockAvailabilityService.stockByOsn(styles.map { it.osn }.toSet())
        val firstDates = loadFirstDatesByOsns(styles.map { it.osn })
        batches.forEach { batch ->
            val rows = stylesByBatch[batch.id].orEmpty()
            var suggestions = 0
            var lowStock = 0
            var outOfStock = 0
            var focus = 0
            rows.forEach { style ->
                val metrics = stockMetrics(
                    style,
                    stockByOsn[style.osn] ?: StockAvailabilityService.StockCell(),
                    DEFAULT_WARN_DAYS
                )
                if (metrics.optimizationNeeded) suggestions++
                when (metrics.stockStatus) {
                    "LOW_STOCK" -> lowStock++
                    "OUT_OF_STOCK" -> outOfStock++
                }
                if (focusTags(firstDates[style.osn], batch.endDate, style.dailySales, batch).isNotEmpty()) {
                    focus++
                }
            }
            batch.suggestionCount = suggestions
            batch.lowStockCount = lowStock
            batch.outOfStockCount = outOfStock
            batch.focusCount = focus
            batch.msnCount = rows.sumOf { it.msnCount }
        }
    }

    fun detail(batchId: Long): MonitorBatchDetailView {
        val batch = requireBatch(batchId)
        val summary = styleMapper.selectSummary(batchId) ?: MonitorStyleSummaryView()
        val selectedCount = selectionOsns(batchId).size
        val selectedMsnCount = if (selectedCount == 0) {
            0
        } else {
            selectionMapper.countMsnByBatchIds(listOf(batchId)).firstOrNull()?.cnt ?: 0
        }
        return MonitorBatchDetailView(
            batch = batch,
            summary = summary,
            categories = styleMapper.selectCategories(batchId),
            manualTags = tagMapper.selectDistinctTags(batchId),
            selectedCount = selectedCount,
            selectedMsnCount = selectedMsnCount
        )
    }

    @Transactional
    fun create(payload: MonitorBatchPayload, operator: String): Long {
        val (start, osns) = validate(payload)
        val now = LocalDateTime.now()
        val entity = CompassMonitorBatchEntity(
            name = payload.name.trim(),
            startDate = start,
            endDate = null,
            status = "ACTIVE",
            stoppedAt = null,
            highExposureRatio = payload.highExposureRatio,
            lowExposureRatio = payload.lowExposureRatio,
            lowExposureActual = payload.lowExposureActual,
            highExposureActual = payload.highExposureActual,
            highClickRate = payload.highClickRate,
            lowClickRate = payload.lowClickRate,
            highFavCartRatio = payload.highFavCartRatio,
            lowFavCartRatio = payload.lowFavCartRatio,
            lowFavCartActual = payload.lowFavCartActual,
            highFavCartActual = payload.highFavCartActual,
            hotDailySales = payload.hotDailySales,
            warmDailySales = payload.warmDailySales,
            slowDailySales = payload.slowDailySales,
            createdBy = operator,
            createTime = now,
            updateTime = now
        )
        batchMapper.insert(entity)
        val batchId = entity.id!!
        replaceSelection(batchId, osns)
        compute(entity.copy())
        return batchId
    }

    @Transactional
    fun update(batchId: Long, payload: MonitorBatchPayload) {
        val existing = requireBatch(batchId)
        val (start, osns) = validate(payload)
        val updated = existing.copy(
            name = payload.name.trim(),
            startDate = start,
            highExposureRatio = payload.highExposureRatio,
            lowExposureRatio = payload.lowExposureRatio,
            lowExposureActual = payload.lowExposureActual,
            highExposureActual = payload.highExposureActual,
            highClickRate = payload.highClickRate,
            lowClickRate = payload.lowClickRate,
            highFavCartRatio = payload.highFavCartRatio,
            lowFavCartRatio = payload.lowFavCartRatio,
            lowFavCartActual = payload.lowFavCartActual,
            highFavCartActual = payload.highFavCartActual,
            hotDailySales = payload.hotDailySales,
            warmDailySales = payload.warmDailySales,
            slowDailySales = payload.slowDailySales,
            updateTime = LocalDateTime.now()
        )
        batchMapper.updateById(updated)
        replaceSelection(batchId, osns)
        // 已停止的批次只保存配置，恢复监控时再按最新数据重算
        if (updated.status == "ACTIVE") {
            compute(updated)
        }
    }

    @Transactional
    fun recalculate(batchId: Long) {
        val batch = requireBatch(batchId)
        if (batch.status == "STOPPED") {
            throw IllegalArgumentException("批次已停止监控，请先恢复监控")
        }
        compute(batch)
    }

    /** 停止监控：冻结当前快照，后续导入不再自动重算。 */
    @Transactional
    fun stop(batchId: Long) {
        val batch = requireBatch(batchId)
        if (batch.status == "STOPPED") return
        val now = LocalDateTime.now()
        batchMapper.update(
            null,
            UpdateWrapper<CompassMonitorBatchEntity>().eq("id", batchId)
                .set("status", "STOPPED")
                .set("stopped_at", now)
                .set("update_time", now)
        )
    }

    /** 恢复监控：从起始日期继续按最新数据重算。 */
    @Transactional
    fun resume(batchId: Long) {
        val batch = requireBatch(batchId)
        if (batch.status == "ACTIVE") return
        val now = LocalDateTime.now()
        batchMapper.update(
            null,
            UpdateWrapper<CompassMonitorBatchEntity>().eq("id", batchId)
                .set("status", "ACTIVE")
                .set("stopped_at", null)
                .set("update_time", now)
        )
        compute(batch.copy(status = "ACTIVE", stoppedAt = null))
    }

    /** 罗盘导入完成后自动重算所有监控中的批次。 */
    fun recalculateActiveBatches() {
        val active = batchMapper.selectList(
            QueryWrapper<CompassMonitorBatchEntity>().eq("status", "ACTIVE")
        )
        active.forEach { batch ->
            try {
                compute(batch)
            } catch (e: Exception) {
                log.warn("自动重算监控批次 {} 失败", batch.id, e)
            }
        }
    }

    @Transactional
    fun delete(batchId: Long) {
        requireBatch(batchId)
        styleMapper.delete(QueryWrapper<CompassMonitorStyleEntity>().eq("batch_id", batchId))
        tagMapper.delete(QueryWrapper<CompassMonitorStyleTagEntity>().eq("batch_id", batchId))
        selectionMapper.delete(QueryWrapper<CompassMonitorBatchStyleEntity>().eq("batch_id", batchId))
        batchMapper.deleteById(batchId)
    }

    /** 选款弹窗的候选款式（按款号聚合，支持关键词/分类与分页）。 */
    fun pageStyleOptions(
        pageNum: Long,
        pageSize: Long,
        keyword: String?,
        category: String?
    ): Page<MonitorStyleOptionView> {
        val current = pageNum.coerceAtLeast(1)
        val size = pageSize.coerceIn(1, 100)
        val kw = keyword?.trim()?.takeIf { it.isNotEmpty() }
        val cat = category?.trim()?.takeIf { it.isNotEmpty() }
        val total = styleMapper.countStyleOptions(kw, cat)
        val records = if (total == 0L) {
            emptyList()
        } else if (kw == null && cat == null) {
            // 无搜索条件：先轻量分页，再仅对当前页补货号统计与展示信息
            val aggregates = styleMapper.pageStyleOptionAggregates((current - 1) * size, size)
            val statsMap = if (aggregates.isEmpty()) {
                emptyMap()
            } else {
                styleMapper.selectStyleOptionStatsByOsns(aggregates.map { it.osn })
                    .associateBy { it.osn }
            }
            val infoMap = if (aggregates.isEmpty()) {
                emptyMap()
            } else {
                styleMapper.selectStyleInfoByLastDates(aggregates).associateBy { it.osn }
            }
            aggregates.map { agg ->
                val stats = statsMap[agg.osn]
                val info = infoMap[agg.osn]
                MonitorStyleOptionView(
                    osn = agg.osn,
                    msn = stats?.msn.orEmpty(),
                    styleName = info?.styleName.orEmpty(),
                    imageUrl = info?.imageUrl,
                    categoryId = info?.categoryId,
                    categoryName = info?.categoryName ?: "未分类",
                    msnCount = stats?.msnCount ?: 0,
                    lastStatDate = agg.lastDate?.toString()
                )
            }
        } else {
            styleMapper.pageStyleOptions(kw, cat, (current - 1) * size, size)
        }
        val page = Page<MonitorStyleOptionView>(current, size, total)
        page.records = records
        return page
    }

    fun optionCategories(): List<String> = styleMapper.selectOptionCategories()

    /** 批量添加：解析粘贴的货号/款号，返回命中的款式与未命中编码。 */
    fun resolveStyleCodes(raw: String): MonitorStyleCodeResolveResult {
        val codes = raw.split(Regex("[\\s,，;；、]+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (codes.isEmpty()) throw IllegalArgumentException("请输入要添加的货号或款号")
        if (codes.size > 1000) throw IllegalArgumentException("单次最多添加 1000 个货号/款号")
        if (codes.any { it.length > 64 }) throw IllegalArgumentException("货号/款号长度不能超过 64 字")
        val matches = styleMapper.selectCodeMatches(codes)
        val osns = matches.map { it.osn }.distinct()
        val matchedCodes = matches.asSequence()
            .flatMap { sequenceOf(it.osn, it.msn) }
            .filter { it.isNotEmpty() }
            .map { it.uppercase() }
            .toSet()
        val styles = osns.chunked(500).flatMap { styleMapper.selectStyleOptionsByOsns(it) }
        val msnToOsn = matches.asSequence()
            .filter { it.msn.isNotBlank() }
            .associate { it.msn.uppercase() to it.osn }
        val osnLookup = matches.asSequence()
            .associate { it.osn.uppercase() to it.osn }
        val resolvedCodes = codes.mapNotNull { code ->
            val normalized = code.uppercase()
            val osn = msnToOsn[normalized] ?: osnLookup[normalized] ?: return@mapNotNull null
            MonitorStyleResolvedCode(code = normalized, osn = osn)
        }
        return MonitorStyleCodeResolveResult(
            styles = styles,
            resolvedCodes = resolvedCodes,
            unmatched = codes.filterNot { it.uppercase() in matchedCodes }
        )
    }

    /** 批次已选款式（编辑回显，包含暂无数据的款号） */
    fun selectedStyles(batchId: Long): List<MonitorStyleOptionView> {
        requireBatch(batchId)
        val osns = selectionOsns(batchId)
        if (osns.isEmpty()) return emptyList()
        val found = styleMapper.selectStyleOptionsByOsns(osns).associateBy { it.osn }
        return osns.map { found[it] ?: MonitorStyleOptionView(osn = it, styleName = it) }
    }

    fun pageStyles(
        batchId: Long,
        pageNum: Long,
        pageSize: Long,
        keyword: String?,
        category: String?,
        tag: String?,
        focus: String?,
        stockStatus: String?,
        sortBy: String?,
        sortOrder: String?,
        warnDays: Int = 14,
        osns: List<String>? = null,
        msns: List<String>? = null
    ): Page<MonitorStyleView> {
        val batch = requireBatch(batchId)
        val end = batch.endDate ?: styleMapper.selectMaxStatDate(batch.startDate)
        val focusTag = focusTagOf(focus)
        val wrapper = QueryWrapper<CompassMonitorStyleEntity>().eq("batch_id", batchId)
        val osnFilters = normalizeCodeFilter(osns)
        if (osnFilters != null) {
            wrapper.`in`("osn", osnFilters)
        }
        val msnFilters = normalizeCodeFilter(msns)
        if (msnFilters != null) {
            // 货号精确命中后换算成款号，与款号筛选一起走数据库分页
            val matchedOsns = styleMapper.selectCodeMatches(msnFilters.toList())
                .filter { it.msn.uppercase() in msnFilters }
                .map { it.osn }
                .distinct()
            if (matchedOsns.isEmpty()) {
                return Page(pageNum.coerceAtLeast(1), pageSize.coerceIn(1, 100), 0)
            }
            wrapper.`in`("osn", matchedOsns)
        }
        if (!keyword.isNullOrBlank()) {
            val kw = keyword.trim()
            wrapper.and { it.like("osn", kw).or().like("style_name", kw) }
        }
        if (!category.isNullOrBlank()) {
            wrapper.eq("category_name", category.trim())
        }
        if (!tag.isNullOrBlank()) {
            val t = tag.trim()
            val manualOsns = tagMapper.selectOsnByTag(batchId, t)
            wrapper.and { w ->
                w.apply("FIND_IN_SET({0}, auto_tags) > 0", t)
                if (manualOsns.isNotEmpty()) w.or().`in`("osn", manualOsns)
            }
        }
        if (focusTag != null) {
            // 重点关注依赖首次上架时间（全局 MIN 推导），先算出命中的款号再走数据库分页
            val allStyles = styleMapper.selectList(
                QueryWrapper<CompassMonitorStyleEntity>().eq("batch_id", batchId)
            )
            val allFirstDates = loadFirstDatesByOsns(allStyles.map { it.osn })
            val matchedOsns = allStyles.asSequence()
                .filter { style ->
                    focusTag in focusTags(allFirstDates[style.osn], end, style.dailySales, batch)
                }
                .map { it.osn }
                .distinct()
                .toList()
            if (matchedOsns.isEmpty()) {
                return Page<MonitorStyleView>(pageNum, pageSize, 0)
            }
            wrapper.`in`("osn", matchedOsns)
        }
        val column = when (sortBy) {
            "exposureUv" -> "exposure_uv"
            "detailUv" -> "detail_uv"
            "clickRate" -> "click_rate"
            "favCartCount" -> "fav_cart_count"
            "exposureRatio" -> "exposure_ratio"
            "favCartRatio" -> "fav_cart_ratio"
            "salesQty" -> "sales_qty"
            "salesAmount" -> "sales_amount"
            "dailySales" -> "daily_sales"
            else -> "daily_sales"
        }
        if (sortOrder.equals("asc", ignoreCase = true)) {
            wrapper.orderByAsc(column)
        } else {
            wrapper.orderByDesc(column)
        }
        wrapper.orderByDesc("id")

        val warn = warnDays.coerceIn(1, 180)
        val statusFilter = stockStatus?.trim()?.takeIf { it in STOCK_STATUSES }
        if (statusFilter != null) {
            // 库存状态依赖库存快照计算，无法在 SQL 中过滤，命中时先取全量再内存筛选分页
            val filtered = buildStyleViews(styleMapper.selectList(wrapper), batchId, batch, end, warn)
                .filter { it.stockStatus == statusFilter }
            val current = pageNum.coerceAtLeast(1)
            val size = pageSize.coerceIn(1, 100)
            val from = ((current - 1) * size).coerceAtMost(filtered.size.toLong()).toInt()
            val to = (from + size).coerceAtMost(filtered.size.toLong()).toInt()
            val viewPage = Page<MonitorStyleView>(current, size, filtered.size.toLong())
            viewPage.records = filtered.subList(from, to)
            return viewPage
        }

        val page = styleMapper.selectPage(Page(pageNum, pageSize), wrapper)
        val viewPage = Page<MonitorStyleView>(page.current, page.size, page.total)
        viewPage.records = buildStyleViews(page.records, batchId, batch, end, warn)
        return viewPage
    }

    private fun buildStyleViews(
        records: List<CompassMonitorStyleEntity>,
        batchId: Long,
        batch: CompassMonitorBatchEntity,
        end: LocalDate?,
        warn: Int
    ): List<MonitorStyleView> {
        if (records.isEmpty()) return emptyList()
        val manualTagMap: Map<String, List<String>> = tagMapper.selectList(
            QueryWrapper<CompassMonitorStyleTagEntity>()
                .eq("batch_id", batchId)
                .`in`("osn", records.map { it.osn })
        ).groupBy({ it.osn }, { it.tag })
        val stockByOsn = stockAvailabilityService.stockByOsn(records.map { it.osn }.toSet())
        val firstDates = loadFirstDatesByOsns(records.map { it.osn })
        return records.map { style ->
            val stock = stockByOsn[style.osn] ?: StockAvailabilityService.StockCell()
            val metrics = stockMetrics(style, stock, warn)
            MonitorStyleView(
                id = style.id,
                osn = style.osn,
                styleName = style.styleName,
                imageUrl = style.imageUrl,
                categoryName = style.categoryName,
                msnCount = style.msnCount,
                activeDays = style.activeDays,
                exposureUv = style.exposureUv,
                detailUv = style.detailUv,
                favoriteCount = style.favoriteCount,
                cartUv = style.cartUv,
                favCartCount = style.favCartCount,
                salesQty = style.salesQty,
                salesAmount = style.salesAmount,
                clickRate = style.clickRate,
                dailySales = style.dailySales,
                exposureRatio = style.exposureRatio,
                favCartRatio = style.favCartRatio,
                autoTags = splitTags(style.autoTags),
                manualTags = manualTagMap[style.osn] ?: emptyList(),
                boxStock = stock.boxStock,
                cloudStock = stock.cloudStock,
                totalStock = stock.total,
                sellableDays = metrics.sellableDays,
                conversionRate = metrics.conversionRate,
                stockStatus = metrics.stockStatus,
                suggestions = metrics.suggestions,
                firstListedDate = firstDates[style.osn],
                focusTags = focusTags(firstDates[style.osn], end, style.dailySales, batch)
            )
        }
    }

    /**
     * 货号列表模式：按货号聚合批次所选款式在监控区间内的数据。
     * 货号数据量有限，过滤/排序/分页在内存完成，便于叠加重点关注条件。
     */
    fun pageMsns(
        batchId: Long,
        pageNum: Long,
        pageSize: Long,
        keyword: String?,
        category: String?,
        focus: String?,
        stockStatus: String?,
        sortBy: String?,
        sortOrder: String?,
        warnDays: Int = 14,
        osns: List<String>? = null,
        msns: List<String>? = null
    ): Page<MonitorMsnView> {
        val batch = requireBatch(batchId)
        val current = pageNum.coerceAtLeast(1)
        val size = pageSize.coerceIn(1, 100)
        val end = batch.endDate ?: styleMapper.selectMaxStatDate(batch.startDate)
        if (end == null) {
            return Page<MonitorMsnView>(current, size, 0)
        }
        val aggregates = styleMapper.selectMsnAggregates(batchId, batch.startDate, end)
        if (aggregates.isEmpty()) {
            return Page<MonitorMsnView>(current, size, 0)
        }
        val firstDates = loadFirstDatesByMsns(aggregates.map { it.msn })
        val stockByMsn = stockAvailabilityService.stockByMsn(aggregates.map { it.msn }.toSet())
        val warn = warnDays.coerceIn(1, 180)
        val focusTag = focusTagOf(focus)
        val statusFilter = stockStatus?.trim()?.takeIf { it in STOCK_STATUSES }
        val kw = keyword?.trim()?.takeIf { it.isNotEmpty() }
        val cat = category?.trim()?.takeIf { it.isNotEmpty() }
        val osnFilters = normalizeCodeFilter(osns)
        val msnFilters = normalizeCodeFilter(msns)

        var views = aggregates.map { row ->
            msnView(batch, row, end, firstDates[row.msn], stockByMsn[row.msn], warn)
        }
        if (msnFilters != null) {
            views = views.filter { it.msn.uppercase() in msnFilters }
        }
        if (osnFilters != null) {
            views = views.filter { it.osn.uppercase() in osnFilters }
        }
        if (kw != null) {
            views = views.filter {
                it.msn.contains(kw, ignoreCase = true) ||
                    it.osn.contains(kw, ignoreCase = true) ||
                    it.styleName.contains(kw, ignoreCase = true)
            }
        }
        if (cat != null) {
            views = views.filter { it.categoryName == cat }
        }
        if (focusTag != null) {
            views = views.filter { focusTag in it.focusTags }
        }
        if (statusFilter != null) {
            views = views.filter { it.stockStatus == statusFilter }
        }

        val comparator: Comparator<MonitorMsnView> = when (sortBy) {
            "exposureUv" -> compareBy { it.exposureUv }
            "detailUv" -> compareBy { it.detailUv }
            "clickRate" -> compareBy { it.clickRate }
            "favCartCount" -> compareBy { it.favCartCount }
            "salesQty" -> compareBy { it.salesQty }
            "salesAmount" -> compareBy { it.salesAmount }
            "dailySales" -> compareBy { it.dailySales }
            else -> compareBy { it.dailySales }
        }
        val sorted = if (sortOrder.equals("asc", ignoreCase = true)) {
            views.sortedWith(comparator.thenBy { it.msn })
        } else {
            views.sortedWith(comparator.reversed().thenBy { it.msn })
        }

        val from = ((current - 1) * size).coerceAtMost(sorted.size.toLong()).toInt()
        val to = (from + size).coerceAtMost(sorted.size.toLong()).toInt()
        val page = Page<MonitorMsnView>(current, size, sorted.size.toLong())
        page.records = sorted.subList(from, to)
        return page
    }

    private fun msnView(
        batch: CompassMonitorBatchEntity,
        row: MonitorMsnAggregateRow,
        end: LocalDate,
        firstListedDate: LocalDate?,
        stock: StockAvailabilityService.StockCell?,
        warnDays: Int
    ): MonitorMsnView {
        val stockCell = stock ?: StockAvailabilityService.StockCell()
        val total = stockCell.total
        val days = row.activeDays.coerceAtLeast(1).toBigDecimal()
        val dailySales = row.salesQty.toBigDecimal().divide(days, 3, RoundingMode.HALF_UP)
        val clickRate = if (row.exposureUv > 0) {
            row.detailUv.toBigDecimal().multiply(BigDecimal("100"))
                .divide(row.exposureUv.toBigDecimal(), 2, RoundingMode.HALF_UP)
        } else {
            BigDecimal.ZERO
        }
        val conversionRate = if (row.detailUv > 0) {
            row.salesQty.toBigDecimal().multiply(BigDecimal("100"))
                .divide(row.detailUv.toBigDecimal(), 2, RoundingMode.HALF_UP)
        } else {
            BigDecimal.ZERO
        }
        val sellableDays = if (total > 0 && dailySales > BigDecimal.ZERO) {
            total.toBigDecimal().divide(dailySales, 2, RoundingMode.HALF_UP)
        } else {
            null
        }
        val stockStatus = when {
            total <= 0 && row.salesQty <= 0 -> "NO_STOCK"
            total <= 0 -> "OUT_OF_STOCK"
            row.salesQty <= 0 -> "NO_SALES"
            sellableDays != null && sellableDays <= warnDays.toBigDecimal() -> "LOW_STOCK"
            else -> "NORMAL"
        }
        val dailyExposure = row.exposureUv.toBigDecimal().divide(days, 4, RoundingMode.HALF_UP)
        val dailyFavCart = (row.favoriteCount + row.cartUv).toBigDecimal()
            .divide(days, 4, RoundingMode.HALF_UP)
        val suggestions = buildSuggestions(
            stockStatus = stockStatus,
            sellableDays = sellableDays,
            warnDays = warnDays,
            conversionRate = conversionRate,
            detailUv = row.detailUv,
            lowExposure = row.exposureUv <= 0 || dailyExposure < batch.lowExposureActual.toBigDecimal(),
            lowClick = clickRate < batch.lowClickRate,
            highFavCart = dailyFavCart >= batch.highFavCartActual.toBigDecimal(),
            slowMoving = dailySales < batch.slowDailySales,
            hot = dailySales >= batch.warmDailySales
        )
        return MonitorMsnView(
            msn = row.msn,
            osn = row.osn,
            styleName = row.styleName,
            imageUrl = row.imageUrl,
            categoryName = row.categoryName,
            activeDays = row.activeDays,
            exposureUv = row.exposureUv,
            detailUv = row.detailUv,
            favoriteCount = row.favoriteCount,
            cartUv = row.cartUv,
            favCartCount = row.favoriteCount + row.cartUv,
            salesQty = row.salesQty,
            salesAmount = row.salesAmount,
            clickRate = clickRate,
            dailySales = dailySales,
            boxStock = stockCell.boxStock,
            cloudStock = stockCell.cloudStock,
            totalStock = total,
            sellableDays = sellableDays,
            conversionRate = conversionRate,
            stockStatus = stockStatus,
            suggestions = suggestions.items,
            firstListedDate = firstListedDate,
            focusTags = focusTags(firstListedDate, end, dailySales, batch)
        )
    }

    /** 款式/货号的罗盘明细（按日期/销量倒序，最多 500 条） */
    fun styleSales(batchId: Long, osn: String, msn: String? = null): List<CompassSkuSalesEntity> {
        val batch = requireBatch(batchId)
        val exists = styleMapper.selectCount(
            QueryWrapper<CompassMonitorStyleEntity>().eq("batch_id", batchId).eq("osn", osn)
        ) > 0
        if (!exists) throw IllegalArgumentException("款式不在该批次中：$osn")
        val end = batch.endDate ?: styleMapper.selectMaxStatDate(batch.startDate) ?: batch.startDate
        val wrapper = QueryWrapper<CompassSkuSalesEntity>()
            .eq("osn", osn)
            .ge("stat_date", batch.startDate)
            .le("stat_date", end)
        if (!msn.isNullOrBlank()) {
            wrapper.eq("msn", msn.trim())
        }
        return salesMapper.selectList(
            wrapper
                .orderByDesc("stat_date")
                .orderByDesc("sales_qty")
                .last("LIMIT 500")
        )
    }

    @Transactional
    fun saveManualTags(batchId: Long, payload: MonitorTagPayload, operator: String): List<String> {
        requireBatch(batchId)
        val osn = payload.osn.trim()
        if (osn.isEmpty()) throw IllegalArgumentException("款号不能为空")
        val style = styleMapper.selectOne(
            QueryWrapper<CompassMonitorStyleEntity>().eq("batch_id", batchId).eq("osn", osn)
        ) ?: throw IllegalArgumentException("款式不在该批次中：$osn")
        val autoTags = splitTags(style.autoTags).toSet()
        val tags = normalizeTags(payload.tags).filterNot { it in autoTags }
        tagMapper.delete(
            QueryWrapper<CompassMonitorStyleTagEntity>().eq("batch_id", batchId).eq("osn", osn)
        )
        val now = LocalDateTime.now()
        tags.forEach { tag ->
            tagMapper.insert(
                CompassMonitorStyleTagEntity(
                    batchId = batchId,
                    osn = osn,
                    tag = tag,
                    createdBy = operator,
                    createTime = now
                )
            )
        }
        return tags
    }

    /** 导出批次数据：单 sheet 内依次为销售、库存、优化建议汇总及款式明细。 */
    fun export(batchId: Long, warnDays: Int): MonitorExportFile {
        val batch = requireBatch(batchId)
        val styles = styleMapper.selectList(
            QueryWrapper<CompassMonitorStyleEntity>()
                .eq("batch_id", batchId)
                .orderByDesc("daily_sales")
                .orderByDesc("sales_amount")
                .orderByAsc("osn")
        )
        val osns = styles.map { it.osn }
        val manualTagMap = if (osns.isEmpty()) {
            emptyMap()
        } else {
            tagMapper.selectList(
                QueryWrapper<CompassMonitorStyleTagEntity>()
                    .eq("batch_id", batchId)
                    .`in`("osn", osns)
            ).groupBy({ it.osn }, { it.tag })
        }
        val stockByOsn = stockAvailabilityService.stockByOsn(osns.toSet())
        val msnByOsn = if (osns.isEmpty()) {
            emptyMap()
        } else {
            osns.chunked(500)
                .flatMap { styleMapper.selectStyleOptionsByOsns(it) }
                .associate { it.osn to it.msn }
        }
        val warn = warnDays.coerceIn(1, 180)
        val rows = styles.map { style ->
            val stock = stockByOsn[style.osn] ?: StockAvailabilityService.StockCell()
            ExportRow(
                style = style,
                msn = msnByOsn[style.osn].orEmpty(),
                stock = stock,
                metrics = stockMetrics(style, stock, warn),
                manualTags = manualTagMap[style.osn] ?: emptyList()
            )
        }
        val content = buildWorkbook(batch, rows, warn)
        val safeName = batch.name.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").ifBlank { "批次$batchId" }
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmm"))
        return MonitorExportFile("款式监控_${safeName}_$stamp.xlsx", content)
    }

    // ===================== 计算 =====================

    private data class CategoryAverage(val exposure: BigDecimal, val favCart: BigDecimal)

    private fun compute(batch: CompassMonitorBatchEntity) {
        val batchId = batch.id ?: return
        val end = styleMapper.selectMaxStatDate(batch.startDate)
        val days = if (end != null) styleMapper.selectDataDays(batch.startDate, end) ?: 0 else 0
        val aggregates = if (end != null) {
            styleMapper.selectAggregates(batch.startDate, end)
        } else {
            emptyList()
        }
        val selected = selectionOsns(batchId).toSet()

        // 品类均值按「款式有效天数」加权，与款式自身的日均口径保持一致
        val categoryAverages = aggregates
            .groupBy { it.categoryName.ifBlank { "未分类" } }
            .mapValues { (_, rows) ->
                val totalDays = rows.sumOf { it.activeDays.coerceAtLeast(1) }.toBigDecimal()
                CategoryAverage(
                    exposure = rows.sumOf { it.exposureUv }.toBigDecimal()
                        .divide(totalDays, 4, RoundingMode.HALF_UP),
                    favCart = rows.sumOf { it.favoriteCount + it.cartUv }.toBigDecimal()
                        .divide(totalDays, 4, RoundingMode.HALF_UP)
                )
            }

        val styles = aggregates.asSequence()
            .filter { it.osn in selected }
            .map { row ->
                val category = row.categoryName.ifBlank { "未分类" }
                val average = categoryAverages.getValue(category)
                val favCart = row.favoriteCount + row.cartUv
                val styleDays = row.activeDays.coerceAtLeast(1).toBigDecimal()
                val clickRate = if (row.exposureUv > 0) {
                    row.detailUv.toBigDecimal().multiply(BigDecimal("100"))
                        .divide(row.exposureUv.toBigDecimal(), 2, RoundingMode.HALF_UP)
                } else BigDecimal.ZERO
                val dailyExposure = row.exposureUv.toBigDecimal().divide(styleDays, 4, RoundingMode.HALF_UP)
                val dailyFavCart = favCart.toBigDecimal().divide(styleDays, 4, RoundingMode.HALF_UP)
                val dailySales = row.salesQty.toBigDecimal().divide(styleDays, 3, RoundingMode.HALF_UP)
                val exposureRatio = if (average.exposure > BigDecimal.ZERO) {
                    dailyExposure.divide(average.exposure, 4, RoundingMode.HALF_UP)
                } else BigDecimal.ZERO
                val favCartRatio = if (average.favCart > BigDecimal.ZERO) {
                    dailyFavCart.divide(average.favCart, 4, RoundingMode.HALF_UP)
                } else BigDecimal.ZERO

                CompassMonitorStyleEntity(
                    batchId = batchId,
                    osn = row.osn,
                    styleName = row.styleName,
                    imageUrl = row.imageUrl,
                    categoryId = row.categoryId,
                    categoryName = category,
                    msnCount = row.msnCount,
                    activeDays = row.activeDays,
                    exposureUv = row.exposureUv,
                    detailUv = row.detailUv,
                    favoriteCount = row.favoriteCount,
                    cartUv = row.cartUv,
                    favCartCount = favCart,
                    salesQty = row.salesQty,
                    salesAmount = row.salesAmount,
                    clickRate = clickRate,
                    dailySales = dailySales,
                    exposureRatio = exposureRatio,
                    favCartRatio = favCartRatio,
                    autoTags = buildAutoTags(
                        batch, row, dailyExposure, dailyFavCart,
                        exposureRatio, favCartRatio, clickRate, dailySales
                    )
                )
            }
            .toList()

        styleMapper.delete(QueryWrapper<CompassMonitorStyleEntity>().eq("batch_id", batchId))
        styles.chunked(500).forEach { styleMapper.batchInsert(it) }
        val now = LocalDateTime.now()
        batchMapper.update(
            null,
            UpdateWrapper<CompassMonitorBatchEntity>().eq("id", batchId)
                .set("style_count", styles.size)
                .set("data_days", days)
                .set("end_date", end)
                .set("computed_at", now)
                .set("update_time", now)
        )
    }

    private fun buildAutoTags(
        batch: CompassMonitorBatchEntity,
        row: MonitorStyleAggregateRow,
        dailyExposure: BigDecimal,
        dailyFavCart: BigDecimal,
        exposureRatio: BigDecimal,
        favCartRatio: BigDecimal,
        clickRate: BigDecimal,
        dailySales: BigDecimal
    ): String {
        val tags = mutableListOf<String>()
        if (row.exposureUv > 0) {
            if (
                exposureRatio >= batch.highExposureRatio &&
                dailyExposure >= batch.highExposureActual.toBigDecimal()
            ) {
                tags += "高曝光"
            } else if (
                exposureRatio < batch.lowExposureRatio ||
                dailyExposure < batch.lowExposureActual.toBigDecimal()
            ) {
                tags += "低曝光"
            }
            if (clickRate >= batch.highClickRate) {
                tags += "高点击"
            } else if (clickRate < batch.lowClickRate) {
                tags += "低点击"
            }
            if (
                favCartRatio >= batch.highFavCartRatio &&
                dailyFavCart >= batch.highFavCartActual.toBigDecimal()
            ) {
                tags += "高收藏加购"
            } else if (
                favCartRatio < batch.lowFavCartRatio ||
                dailyFavCart < batch.lowFavCartActual.toBigDecimal()
            ) {
                tags += "低收藏加购"
            }
        }
        when {
            dailySales >= batch.hotDailySales -> tags += "爆款"
            dailySales >= batch.warmDailySales -> tags += "热销"
            dailySales < batch.slowDailySales -> tags += "滞销"
        }
        return tags.joinToString(",")
    }

    // ===================== 库存 / 优化建议 =====================

    private data class StockMetrics(
        val sellableDays: BigDecimal?,
        val conversionRate: BigDecimal,
        val stockStatus: String,
        val suggestions: List<String>,
        val optimizationNeeded: Boolean
    )

    private data class SuggestionResult(
        val items: List<String>,
        val optimizationNeeded: Boolean
    )

    private data class ExportRow(
        val style: CompassMonitorStyleEntity,
        val msn: String,
        val stock: StockAvailabilityService.StockCell,
        val metrics: StockMetrics,
        val manualTags: List<String>
    )

    private fun stockMetrics(
        style: CompassMonitorStyleEntity,
        stock: StockAvailabilityService.StockCell,
        warnDays: Int
    ): StockMetrics {
        val total = stock.total
        val sellableDays = if (total > 0 && style.dailySales > BigDecimal.ZERO) {
            total.toBigDecimal().divide(style.dailySales, 2, RoundingMode.HALF_UP)
        } else {
            null
        }
        val conversionRate = if (style.detailUv > 0) {
            style.salesQty.toBigDecimal().multiply(BigDecimal("100"))
                .divide(style.detailUv.toBigDecimal(), 2, RoundingMode.HALF_UP)
        } else {
            BigDecimal.ZERO
        }
        val stockStatus = when {
            total <= 0 && style.salesQty <= 0 -> "NO_STOCK"
            total <= 0 -> "OUT_OF_STOCK"
            style.salesQty <= 0 -> "NO_SALES"
            sellableDays != null && sellableDays <= warnDays.toBigDecimal() -> "LOW_STOCK"
            else -> "NORMAL"
        }
        val tags = splitTags(style.autoTags)
        val result = buildSuggestions(
            stockStatus = stockStatus,
            sellableDays = sellableDays,
            warnDays = warnDays,
            conversionRate = conversionRate,
            detailUv = style.detailUv,
            lowExposure = style.exposureUv <= 0 || "低曝光" in tags,
            lowClick = "低点击" in tags,
            highFavCart = "高收藏加购" in tags,
            slowMoving = "滞销" in tags,
            hot = "爆款" in tags || "热销" in tags
        )
        return StockMetrics(
            sellableDays = sellableDays,
            conversionRate = conversionRate,
            stockStatus = stockStatus,
            suggestions = result.items,
            optimizationNeeded = result.optimizationNeeded
        )
    }

    /**
     * 优化建议：断货/库存预警优先提示补货；其余按曝光、点击、转化、动销依次给出运营动作。
     * optimizationNeeded 标记是否存在可执行的运营优化项（补货类与兜底提示不计入）。
     */
    private fun buildSuggestions(
        stockStatus: String,
        sellableDays: BigDecimal?,
        warnDays: Int,
        conversionRate: BigDecimal,
        detailUv: Long,
        lowExposure: Boolean,
        lowClick: Boolean,
        highFavCart: Boolean,
        slowMoving: Boolean,
        hot: Boolean
    ): SuggestionResult {
        when (stockStatus) {
            "OUT_OF_STOCK" -> return SuggestionResult(
                listOf("已断货，建议立即补货"), optimizationNeeded = false
            )
            "LOW_STOCK" -> return SuggestionResult(
                listOf("总库存仅可售 ${formatDays(sellableDays)} 天（预警 $warnDays 天），建议尽快补货"),
                optimizationNeeded = false
            )
            "NO_STOCK" -> return SuggestionResult(
                listOf("无库存且无动销，建议评估是否继续铺货或清退"), optimizationNeeded = true
            )
            "NO_SALES" -> return SuggestionResult(
                listOf("有库存但近期无动销，建议调整陈列/推广或降价清理库存"),
                optimizationNeeded = true
            )
        }
        val suggestions = mutableListOf<String>()
        if (lowExposure) {
            suggestions += "曝光偏低，建议优化标题关键词与主图，提升搜索/推荐曝光"
        }
        if (lowClick) {
            suggestions += "点击率偏低，建议优化主图与卖点文案，提升点击"
        }
        if (detailUv >= MIN_DETAIL_UV && conversionRate < LOW_CONVERSION_RATE) {
            suggestions += "商详转化偏低（${conversionRate.toPlainString()}%），建议优化详情页并考虑降价/促销"
        } else if (highFavCart && !hot) {
            suggestions += "收藏加购高但未形成转化，建议限时折扣或优惠券促下单"
        }
        if (slowMoving && sellableDays != null && sellableDays > HIGH_STOCK_DAYS) {
            suggestions += "库存偏高且动销慢，建议降价清仓并控制补货"
        }
        if (suggestions.isEmpty()) {
            val fallback = if (hot) {
                "表现良好，建议保持推广节奏并关注库存消耗"
            } else {
                "暂无明显问题，建议持续观察数据变化"
            }
            return SuggestionResult(listOf(fallback), optimizationNeeded = false)
        }
        return SuggestionResult(suggestions.take(3), optimizationNeeded = true)
    }

    private fun formatDays(days: BigDecimal?): String =
        days?.setScale(1, RoundingMode.HALF_UP)?.stripTrailingZeros()?.toPlainString() ?: "-"

    private fun stockStatusLabel(status: String): String = when (status) {
        "OUT_OF_STOCK" -> "已断货"
        "LOW_STOCK" -> "库存预警"
        "NORMAL" -> "正常"
        "NO_SALES" -> "无动销"
        "NO_STOCK" -> "无库存"
        else -> status
    }

    // ===================== 导出 =====================

    private fun buildWorkbook(
        batch: CompassMonitorBatchEntity,
        rows: List<ExportRow>,
        warnDays: Int
    ): ByteArray {
        XSSFWorkbook().use { workbook ->
            val sheet = workbook.createSheet("款式监控")
            val formatFactory = workbook.createDataFormat()
            val lastCol = DETAIL_HEADERS.size - 1

            fun <T : CellStyle> thinBorders(style: T): T {
                style.borderTop = BorderStyle.THIN
                style.borderBottom = BorderStyle.THIN
                style.borderLeft = BorderStyle.THIN
                style.borderRight = BorderStyle.THIN
                return style
            }

            val boldFont = workbook.createFont().apply { bold = true }
            val titleFont = workbook.createFont().apply {
                bold = true
                fontHeightInPoints = 16
                color = IndexedColors.WHITE.index
            }
            val headerFont = workbook.createFont().apply {
                bold = true
                fontHeightInPoints = 10
                color = IndexedColors.WHITE.index
            }
            val sectionFont = workbook.createFont().apply {
                bold = true
                fontHeightInPoints = 12
                color = IndexedColors.DARK_BLUE.index
            }
            val metaFont = workbook.createFont().apply {
                fontHeightInPoints = 10
                color = IndexedColors.GREY_50_PERCENT.index
            }
            val dangerFont = workbook.createFont().apply {
                bold = true
                color = IndexedColors.RED.index
            }
            val warnFont = workbook.createFont().apply {
                bold = true
                color = IndexedColors.ORANGE.index
            }
            val mutedFont = workbook.createFont().apply {
                color = IndexedColors.GREY_50_PERCENT.index
            }

            val titleStyle = workbook.createCellStyle().apply {
                setFont(titleFont)
                fillForegroundColor = IndexedColors.DARK_BLUE.index
                fillPattern = FillPatternType.SOLID_FOREGROUND
                alignment = HorizontalAlignment.CENTER
                verticalAlignment = VerticalAlignment.CENTER
            }
            val metaStyle = workbook.createCellStyle().apply {
                setFont(metaFont)
                alignment = HorizontalAlignment.LEFT
                verticalAlignment = VerticalAlignment.CENTER
            }
            val sectionStyle = workbook.createCellStyle().apply {
                setFont(sectionFont)
                fillForegroundColor = IndexedColors.LIGHT_CORNFLOWER_BLUE.index
                fillPattern = FillPatternType.SOLID_FOREGROUND
                alignment = HorizontalAlignment.LEFT
                verticalAlignment = VerticalAlignment.CENTER
            }
            val blockLabelStyle = thinBorders(workbook.createCellStyle().apply {
                setFont(boldFont)
                fillForegroundColor = IndexedColors.GREY_25_PERCENT.index
                fillPattern = FillPatternType.SOLID_FOREGROUND
                alignment = HorizontalAlignment.LEFT
                verticalAlignment = VerticalAlignment.CENTER
            })
            val numberStyle = thinBorders(workbook.createCellStyle().apply {
                dataFormat = formatFactory.getFormat("#,##0")
                alignment = HorizontalAlignment.RIGHT
                verticalAlignment = VerticalAlignment.CENTER
            })
            val decimalStyle = thinBorders(workbook.createCellStyle().apply {
                dataFormat = formatFactory.getFormat("#,##0.00")
                alignment = HorizontalAlignment.RIGHT
                verticalAlignment = VerticalAlignment.CENTER
            })
            val amountStyle = thinBorders(workbook.createCellStyle().apply {
                dataFormat = formatFactory.getFormat("¥#,##0.00")
                alignment = HorizontalAlignment.RIGHT
                verticalAlignment = VerticalAlignment.CENTER
            })
            val headerStyle = thinBorders(workbook.createCellStyle().apply {
                setFont(headerFont)
                fillForegroundColor = IndexedColors.DARK_TEAL.index
                fillPattern = FillPatternType.SOLID_FOREGROUND
                alignment = HorizontalAlignment.CENTER
                verticalAlignment = VerticalAlignment.CENTER
                wrapText = true
            })
            val textStyle = thinBorders(workbook.createCellStyle().apply {
                alignment = HorizontalAlignment.LEFT
                verticalAlignment = VerticalAlignment.CENTER
                wrapText = true
            })
            val suggestionStyle = thinBorders(workbook.createCellStyle().apply {
                alignment = HorizontalAlignment.LEFT
                verticalAlignment = VerticalAlignment.CENTER
                wrapText = true
            })
            val statusDangerStyle = thinBorders(workbook.createCellStyle().apply {
                setFont(dangerFont)
                alignment = HorizontalAlignment.CENTER
                verticalAlignment = VerticalAlignment.CENTER
            })
            val statusWarnStyle = thinBorders(workbook.createCellStyle().apply {
                setFont(warnFont)
                alignment = HorizontalAlignment.CENTER
                verticalAlignment = VerticalAlignment.CENTER
            })
            val statusMutedStyle = thinBorders(workbook.createCellStyle().apply {
                setFont(mutedFont)
                alignment = HorizontalAlignment.CENTER
                verticalAlignment = VerticalAlignment.CENTER
            })
            val statusNormalStyle = thinBorders(workbook.createCellStyle().apply {
                alignment = HorizontalAlignment.CENTER
                verticalAlignment = VerticalAlignment.CENTER
            })

            var rowIndex = 0
            val titleRow = sheet.createRow(rowIndex++)
            titleRow.heightInPoints = 32f
            titleRow.createCell(0).apply {
                setCellValue("款式监控数据汇总 - ${batch.name}")
                cellStyle = titleStyle
            }
            sheet.addMergedRegion(CellRangeAddress(0, 0, 0, lastCol))

            val metaRange = if (batch.endDate != null) {
                "${batch.startDate} ~ ${batch.endDate}"
            } else {
                "${batch.startDate} 起"
            }
            val metaRow = sheet.createRow(rowIndex++)
            metaRow.heightInPoints = 20f
            metaRow.createCell(0).apply {
                setCellValue(
                    "监控区间：$metaRange ｜ 数据天数：${batch.dataDays} 天 ｜ 款式数：${rows.size} ｜ " +
                        "批次状态：${if (batch.status == "ACTIVE") "监控中" else "已停止"} ｜ " +
                        "库存预警：$warnDays 天 ｜ 导出时间：" +
                        LocalDateTime.now().format(EXPORT_TIME_FORMAT)
                )
                cellStyle = metaStyle
            }
            sheet.addMergedRegion(CellRangeAddress(1, 1, 0, lastCol))
            sheet.createRow(rowIndex++)

            val totalExposure = rows.sumOf { it.style.exposureUv }
            val totalDetail = rows.sumOf { it.style.detailUv }
            val totalFavCart = rows.sumOf { it.style.favCartCount }
            val totalSales = rows.sumOf { it.style.salesQty }
            val totalAmount = rows.fold(BigDecimal.ZERO) { acc, row -> acc + row.style.salesAmount }
            val totalBox = rows.sumOf { it.stock.boxStock }
            val totalCloud = rows.sumOf { it.stock.cloudStock }
            val totalStock = rows.sumOf { it.stock.total }
            val outCount = rows.count { it.metrics.stockStatus == "OUT_OF_STOCK" }
            val lowCount = rows.count { it.metrics.stockStatus == "LOW_STOCK" }
            val restockCount = outCount + lowCount
            val optimizeCount = rows.count { it.metrics.optimizationNeeded }
            val lowExposureCount = rows.count { "低曝光" in splitTags(it.style.autoTags) }
            val lowClickCount = rows.count { "低点击" in splitTags(it.style.autoTags) }
            val lowConversionCount = rows.count {
                it.style.detailUv >= MIN_DETAIL_UV && it.metrics.conversionRate < LOW_CONVERSION_RATE
            }
            val slowCount = rows.count { "滞销" in splitTags(it.style.autoTags) }
            val highFavCartCount = rows.count { "高收藏加购" in splitTags(it.style.autoTags) }
            val overallClickRate = if (totalExposure > 0) {
                totalDetail.toDouble() * 100 / totalExposure
            } else {
                0.0
            }
            val overallConversion = if (totalDetail > 0) {
                totalSales.toDouble() * 100 / totalDetail
            } else {
                0.0
            }
            val avgDailySales = if (batch.dataDays > 0) {
                totalSales.toDouble() / batch.dataDays
            } else {
                0.0
            }

            fun writeSection(title: String) {
                val row = sheet.createRow(rowIndex++)
                row.heightInPoints = 22f
                row.createCell(0).apply {
                    setCellValue(title)
                    cellStyle = sectionStyle
                }
                sheet.addMergedRegion(CellRangeAddress(row.rowNum, row.rowNum, 0, 3))
            }

            fun writeMetrics(
                label1: String,
                value1: Double,
                style1: XSSFCellStyle,
                label2: String,
                value2: Double,
                style2: XSSFCellStyle
            ) {
                val row = sheet.createRow(rowIndex++)
                row.heightInPoints = 18f
                row.createCell(0).apply {
                    setCellValue(label1)
                    cellStyle = blockLabelStyle
                }
                row.createCell(1).apply {
                    setCellValue(value1)
                    cellStyle = style1
                }
                row.createCell(2).apply {
                    setCellValue(label2)
                    cellStyle = blockLabelStyle
                }
                row.createCell(3).apply {
                    setCellValue(value2)
                    cellStyle = style2
                }
            }

            writeSection("一、销售情况")
            writeMetrics(
                "曝光UV", totalExposure.toDouble(), numberStyle,
                "商详UV", totalDetail.toDouble(), numberStyle
            )
            writeMetrics(
                "整体点击率(%)", overallClickRate, decimalStyle,
                "整体商详转化率(%)", overallConversion, decimalStyle
            )
            writeMetrics(
                "收藏加购", totalFavCart.toDouble(), numberStyle,
                "销量", totalSales.toDouble(), numberStyle
            )
            writeMetrics(
                "销售额(元)", totalAmount.toDouble(), amountStyle,
                "日均销量", avgDailySales, decimalStyle
            )
            writeSection("二、库存情况")
            writeMetrics(
                "箱及仓位净库存", totalBox.toDouble(), numberStyle,
                "云仓可售库存", totalCloud.toDouble(), numberStyle
            )
            writeMetrics(
                "总可售库存", totalStock.toDouble(), numberStyle,
                "断货款数", outCount.toDouble(), numberStyle
            )
            writeMetrics(
                "库存预警款数", lowCount.toDouble(), numberStyle,
                "补货建议款数", restockCount.toDouble(), numberStyle
            )
            writeSection("三、建议优化情况")
            writeMetrics(
                "低曝光款数", lowExposureCount.toDouble(), numberStyle,
                "低点击款数", lowClickCount.toDouble(), numberStyle
            )
            writeMetrics(
                "转化偏低款数", lowConversionCount.toDouble(), numberStyle,
                "滞销款数", slowCount.toDouble(), numberStyle
            )
            writeMetrics(
                "运营优化建议款数", optimizeCount.toDouble(), numberStyle,
                "高收藏加购款数", highFavCartCount.toDouble(), numberStyle
            )
            sheet.createRow(rowIndex++)

            val headerRow = sheet.createRow(rowIndex++)
            headerRow.heightInPoints = 32f
            DETAIL_HEADERS.forEachIndexed { index, title ->
                headerRow.createCell(index).apply {
                    setCellValue(title)
                    cellStyle = headerStyle
                }
            }

            fun statusStyle(status: String): XSSFCellStyle = when (status) {
                "OUT_OF_STOCK" -> statusDangerStyle
                "LOW_STOCK" -> statusWarnStyle
                "NO_SALES", "NO_STOCK" -> statusMutedStyle
                else -> statusNormalStyle
            }

            rows.forEach { row ->
                val entity = row.style
                val metrics = row.metrics
                val activeDays = entity.activeDays.coerceAtLeast(0)
                val dailyExposure = if (activeDays > 0) {
                    entity.exposureUv.toDouble() / activeDays
                } else {
                    0.0
                }
                val dailyFavCart = if (activeDays > 0) {
                    entity.favCartCount.toDouble() / activeDays
                } else {
                    0.0
                }
                val cells = listOf(
                    entity.osn to textStyle,
                    row.msn to textStyle,
                    entity.styleName to textStyle,
                    entity.categoryName to textStyle,
                    entity.msnCount to numberStyle,
                    activeDays to numberStyle,
                    entity.exposureUv to numberStyle,
                    dailyExposure to decimalStyle,
                    entity.detailUv to numberStyle,
                    entity.clickRate to decimalStyle,
                    metrics.conversionRate to decimalStyle,
                    entity.favoriteCount to numberStyle,
                    entity.cartUv to numberStyle,
                    entity.favCartCount to numberStyle,
                    dailyFavCart to decimalStyle,
                    entity.exposureRatio to decimalStyle,
                    entity.favCartRatio to decimalStyle,
                    entity.salesQty to numberStyle,
                    entity.salesAmount to amountStyle,
                    entity.dailySales to decimalStyle,
                    row.stock.boxStock to numberStyle,
                    row.stock.cloudStock to numberStyle,
                    row.stock.total to numberStyle,
                    (metrics.sellableDays ?: "-") to decimalStyle,
                    stockStatusLabel(metrics.stockStatus) to statusStyle(metrics.stockStatus),
                    splitTags(entity.autoTags).joinToString("、") to textStyle,
                    row.manualTags.joinToString("、") to textStyle,
                    metrics.suggestions.joinToString("；") to suggestionStyle
                )
                val dataRow = sheet.createRow(rowIndex++)
                cells.forEachIndexed { index, (value, cellStyle) ->
                    val cell = dataRow.createCell(index)
                    when (value) {
                        is BigDecimal -> cell.setCellValue(value.toDouble())
                        is Int -> cell.setCellValue(value.toDouble())
                        is Long -> cell.setCellValue(value.toDouble())
                        is Double -> cell.setCellValue(value)
                        else -> cell.setCellValue(value.toString())
                    }
                    cell.cellStyle = cellStyle
                }
            }

            val widths = intArrayOf(
                14, 16, 30, 18, 9, 10, 12, 12, 12, 11, 13, 11, 10, 11,
                13, 11, 13, 10, 14, 12, 11, 11, 11, 11, 11, 22, 22, 48
            )
            widths.forEachIndexed { index, width -> sheet.setColumnWidth(index, width * 256) }
            sheet.createFreezePane(0, headerRow.rowNum + 1)
            if (rows.isNotEmpty()) {
                sheet.setAutoFilter(
                    CellRangeAddress(headerRow.rowNum, headerRow.rowNum + rows.size, 0, lastCol)
                )
            }

            ByteArrayOutputStream().use { output ->
                workbook.write(output)
                return output.toByteArray()
            }
        }
    }

    // ===================== 重点关注 =====================

    private fun loadFirstDatesByOsns(osns: Collection<String>): Map<String, LocalDate> {
        val codes = osns.filter { it.isNotBlank() }.distinct()
        if (codes.isEmpty()) return emptyMap()
        return codes.chunked(500)
            .flatMap { styleMapper.selectFirstDatesByOsns(it) }
            .mapNotNull { row -> row.firstDate?.let { row.code to it } }
            .toMap()
    }

    private fun loadFirstDatesByMsns(msns: Collection<String>): Map<String, LocalDate> {
        val codes = msns.filter { it.isNotBlank() }.distinct()
        if (codes.isEmpty()) return emptyMap()
        return codes.chunked(500)
            .flatMap { styleMapper.selectFirstDatesByMsns(it) }
            .mapNotNull { row -> row.firstDate?.let { row.code to it } }
            .toMap()
    }

    /** 前端筛选值 -> 重点关注标签 */
    private fun focusTagOf(focus: String?): String? = when (focus?.trim()?.uppercase()) {
        "LONG_SLOW", "长期滞销" -> FOCUS_LONG_SLOW
        "NEW_FAST", "新品启动快" -> FOCUS_NEW_FAST
        else -> null
    }

    /**
     * 重点关注标签：
     * - 长期滞销：首次上架满 30 天且日均销量低于批次滞销阈值；
     * - 新品启动快：首次上架 14 天内且日均销量达到批次热销阈值。
     * 首次上架时间优先取罗盘导出的「首次上架时间」，缺失时回退到最早统计日期。
     */
    private fun focusTags(
        firstListedDate: LocalDate?,
        endDate: LocalDate?,
        dailySales: BigDecimal,
        batch: CompassMonitorBatchEntity
    ): List<String> {
        if (firstListedDate == null || endDate == null) return emptyList()
        val listedDays = ChronoUnit.DAYS.between(firstListedDate, endDate) + 1
        val tags = mutableListOf<String>()
        if (listedDays >= LONG_LISTED_DAYS && dailySales < batch.slowDailySales) {
            tags += FOCUS_LONG_SLOW
        }
        if (listedDays <= NEW_LISTED_DAYS && dailySales >= batch.warmDailySales) {
            tags += FOCUS_NEW_FAST
        }
        return tags
    }

    // ===================== 校验/工具 =====================

    private fun validate(payload: MonitorBatchPayload): Pair<LocalDate, List<String>> {
        if (payload.name.isBlank()) throw IllegalArgumentException("批次名称不能为空")
        if (payload.name.trim().length > 100) throw IllegalArgumentException("批次名称不能超过 100 字")
        val start = parseDate(payload.startDate, "开始日期")

        val osns = payload.osns.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
        if (osns.isEmpty()) throw IllegalArgumentException("请选择要监控的款式")
        if (osns.any { it.length > 64 }) throw IllegalArgumentException("款号长度不能超过 64 字")

        val numbers = listOf(
            "高曝光倍率" to payload.highExposureRatio,
            "低曝光倍率" to payload.lowExposureRatio,
            "高点击标准" to payload.highClickRate,
            "低点击标准" to payload.lowClickRate,
            "高收藏加购倍率" to payload.highFavCartRatio,
            "低收藏加购倍率" to payload.lowFavCartRatio,
            "爆款日均销售标准" to payload.hotDailySales,
            "热销款日均销售标准" to payload.warmDailySales,
            "滞销款日均销售标准" to payload.slowDailySales
        )
        numbers.forEach { (name, value) ->
            if (value < BigDecimal.ZERO) throw IllegalArgumentException("$name 不能为负数")
        }
        listOf(
            "低曝光实际值" to payload.lowExposureActual,
            "高曝光实际值" to payload.highExposureActual,
            "低收藏加购实际值" to payload.lowFavCartActual,
            "高收藏加购实际值" to payload.highFavCartActual
        ).forEach { (name, value) ->
            if (value < 0) throw IllegalArgumentException("$name 不能为负数")
        }
        if (payload.highExposureRatio < payload.lowExposureRatio) {
            throw IllegalArgumentException("高曝光倍率不能低于低曝光倍率")
        }
        if (payload.highExposureActual < payload.lowExposureActual) {
            throw IllegalArgumentException("高曝光实际值不能低于低曝光实际值")
        }
        if (payload.highClickRate < payload.lowClickRate) {
            throw IllegalArgumentException("高点击标准不能低于低点击标准")
        }
        if (payload.highFavCartRatio < payload.lowFavCartRatio) {
            throw IllegalArgumentException("高收藏加购倍率不能低于低收藏加购倍率")
        }
        if (payload.highFavCartActual < payload.lowFavCartActual) {
            throw IllegalArgumentException("高收藏加购实际值不能低于低收藏加购实际值")
        }
        if (payload.hotDailySales < payload.warmDailySales) {
            throw IllegalArgumentException("爆款日均销售标准不能低于热销款标准")
        }
        if (payload.warmDailySales < payload.slowDailySales) {
            throw IllegalArgumentException("热销款日均销售标准不能低于滞销款标准")
        }
        return start to osns
    }

    private fun selectionOsns(batchId: Long): List<String> =
        selectionMapper.selectList(
            QueryWrapper<CompassMonitorBatchStyleEntity>()
                .eq("batch_id", batchId)
                .orderByAsc("id")
        ).map { it.osn }

    private fun replaceSelection(batchId: Long, osns: List<String>) {
        selectionMapper.delete(QueryWrapper<CompassMonitorBatchStyleEntity>().eq("batch_id", batchId))
        val now = LocalDateTime.now()
        osns.chunked(500).forEach { chunk ->
            selectionMapper.batchInsert(batchId, chunk, now)
        }
    }

    private fun parseDate(text: String, label: String): LocalDate =
        runCatching { LocalDate.parse(text.trim()) }
            .getOrElse { throw IllegalArgumentException("${label}格式非法（需 yyyy-MM-dd）：$text") }

    private fun requireBatch(batchId: Long): CompassMonitorBatchEntity =
        batchMapper.selectById(batchId) ?: throw IllegalArgumentException("监控批次不存在：$batchId")

    private fun splitTags(raw: String): List<String> =
        raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun normalizeTags(tags: List<String>): List<String> =
        tags.asSequence()
            .flatMap { it.split(',', '，').asSequence() }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { if (it.length > 20) it.take(20) else it }
            .distinct()
            .take(10)
            .toList()

    /** 批量款号/货号筛选：去空、去重、忽略大小写 */
    private fun normalizeCodeFilter(values: List<String>?): Set<String>? =
        values.orEmpty()
            .asSequence()
            .map { it.trim().uppercase() }
            .filter { it.isNotEmpty() }
            .toSet()
            .takeIf { it.isNotEmpty() }
}
