package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.product.dao.ProductMapper
import com.soofashion.mpts.module.product.dao.ProductMsnPriceMapper
import com.soofashion.mpts.module.product.dao.ProductSkuMapper
import com.soofashion.mpts.module.product.dao.VipPriceBenchmarkMapper
import com.soofashion.mpts.module.product.dao.VipPricePlanMapper
import com.soofashion.mpts.module.product.dao.VipPriceSalesMapper
import com.soofashion.mpts.module.product.dto.ProductPriceImportResult
import com.soofashion.mpts.module.product.dto.ProductPriceTemplateFile
import com.soofashion.mpts.module.product.dto.VipPriceSalesRow
import com.soofashion.mpts.module.product.entity.ProductEntity
import com.soofashion.mpts.module.product.entity.ProductMsnPriceEntity
import com.soofashion.mpts.module.product.entity.ProductSkuEntity
import com.soofashion.mpts.module.product.entity.VipPriceBenchmarkEntity
import com.soofashion.mpts.module.product.entity.VipPricePlanEntity
import com.soofashion.mpts.module.product.entity.VipPricePlanWarningEntity
import com.soofashion.mpts.module.product.vo.VipPriceBenchmarkInfo
import com.soofashion.mpts.module.product.vo.VipPriceLevelRatio
import com.soofashion.mpts.module.product.vo.VipPricePlanVO
import com.soofashion.mpts.module.product.vo.VipPriceWarningVO
import com.soofashion.mpts.module.storage.service.FileStorageService
import org.apache.poi.ss.usermodel.Cell
import org.apache.poi.ss.usermodel.CellType
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 唯品会价格体系：五档价格维护 + 对标价校验 + 价格 Excel 导入
 *
 * 口径：
 * - 唯品价 = 商品销售价（product.sale_price），日常活动价缺省取唯品价；
 * - 对标价按等级取平台导入的该等级对标价，日常活动没有对标价；
 * - 档差：黄金相对日常需低 10% 以上，更高等级每档再低 5% 以上，不满足时高档自动下调；
 * - 警示：高于对标价 / 档差不足 / 含税成本倍率 < 1.8 / 底价倍率 < 0.95 / 同款同等级价格不一致。
 */
@Service
class VipPricePlanService(
    private val planMapper: VipPricePlanMapper,
    private val benchmarkMapper: VipPriceBenchmarkMapper,
    private val warningMapper: com.soofashion.mpts.module.product.dao.VipPricePlanWarningMapper,
    private val skuMapper: ProductSkuMapper,
    private val productMapper: ProductMapper,
    private val msnPriceMapper: ProductMsnPriceMapper,
    private val salesMapper: VipPriceSalesMapper,
    private val productImageService: ProductImageService,
    private val fileStorageService: FileStorageService
) {

    private val log = LoggerFactory.getLogger(VipPricePlanService::class.java)
    private val formatter = DataFormatter()

    companion object {
        const val WARN_OVER_BENCHMARK = "OVER_BENCHMARK"
        const val WARN_GAP = "GAP"
        const val WARN_COST_RATIO = "COST_RATIO"
        const val WARN_FLOOR_RATIO = "FLOOR_RATIO"
        const val WARN_STYLE_DIFF = "STYLE_DIFF"
        const val WARN_NO_BASE = "NO_BASE"

        /** 价格体系导入模板列 */
        val IMPORT_HEADERS = listOf(
            "货号",
            "款号",
            "日常活动价",
            "黄金等级价",
            "白金等级价",
            "超白金new价",
            "特批活动价"
        )

        /** 列表缩略图按 2 倍显示尺寸生成（列内约 52×66），避免加载大图 */
        private const val THUMB_WIDTH = 120
        private const val THUMB_HEIGHT = 152

        private val BENCHMARK_TIME =
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        /** 可排序字段（与前端列一一对应） */
        const val SORT_OSN = "osn"
        const val SORT_MSN = "msn"
        const val SORT_CATEGORY = "category"
        const val SORT_SALE_PRICE = "salePrice"
        const val SORT_DAILY = "dailyPrice"
        const val SORT_GOLD = "goldPrice"
        const val SORT_PLATINUM = "platinumPrice"
        const val SORT_SUPER = "superPlatinumPrice"
        const val SORT_SPECIAL = "specialPrice"
        const val SORT_COST = "costPrice"
        const val SORT_FLOOR = "floorPrice"
        const val SORT_QTY_7D = "salesQty7d"
        const val SORT_AMOUNT_7D = "salesAmount7d"
        const val SORT_STYLE_MAX_SALES = "styleMaxSales7d"

        val SORT_FIELDS = setOf(
            SORT_OSN, SORT_MSN, SORT_CATEGORY, SORT_SALE_PRICE,
            SORT_DAILY, SORT_GOLD, SORT_PLATINUM, SORT_SUPER, SORT_SPECIAL,
            SORT_COST, SORT_FLOOR, SORT_QTY_7D, SORT_AMOUNT_7D, SORT_STYLE_MAX_SALES
        )

        /** 报名表类型 */
        const val REPORT_PREFER = "prefer"
        const val REPORT_ENJOY = "enjoy"
        const val REPORT_RUSH = "rush"

        /** 专享价报名表模板（官网模板，原样复制后写数据） */
        const val TEMPLATE_PREFER = "prefer.xlsx"
        const val TEMPLATE_ENJOY = "enjoy.xlsx"
        const val TEMPLATE_RUSH = "rush.xlsx"

        /** 款式价格体系导出表头 */
        val PRICE_HEADERS = listOf(
            "款号", "SPUID", "货号", "商品MID", "三级品类", "色号",
            "销售价", "日常价", "黄金价", "白金价", "超白金价", "特批价",
            "含税成本", "底价", "近7天销量", "近7天销售额", "款近7天最高销售额"
        )
    }

    /** 分页查询价格体系（支持款号 / 货号批量、三级品类、近 7 天销售排序） */
    fun page(
        pageNum: Long,
        pageSize: Long,
        osns: List<String>? = null,
        msns: List<String>? = null,
        category: List<String>? = null,
        warnOnly: Boolean = false,
        online: Int? = null,
        salesAmountMin: BigDecimal? = null,
        salesAmountMax: BigDecimal? = null,
        styleSalesAmountMin: BigDecimal? = null,
        styleSalesAmountMax: BigDecimal? = null,
        remark: String? = null,
        sortBy: String? = null,
        sortOrder: String? = null,
        priceLevel: Int? = null,
        priceMin: BigDecimal? = null,
        priceMax: BigDecimal? = null,
        warningCodes: List<String>? = null,
        /** 不参与活动等级：选中任一等级未参与即命中 */
        notJoinLevels: List<Int>? = null,
        /** 「查看成本」/「查看底价」权限：无权限时对应字段与倍率不下发，页面照常可用 */
        showCostPrice: Boolean = true,
        showFloorPrice: Boolean = true
    ): Map<String, Any?> {
        var rows = collectRows(
            osns, msns, category, warnOnly, online,
            salesAmountMin, salesAmountMax, styleSalesAmountMin, styleSalesAmountMax, remark,
            priceLevel, priceMin, priceMax, warningCodes, showCostPrice, showFloorPrice, notJoinLevels
        )
        rows = sortRows(rows, sortBy, sortOrder)

        val total = rows.size.toLong()
        val from = ((pageNum - 1) * pageSize).coerceAtLeast(0).toInt()
        val to = (from + pageSize).coerceAtMost(rows.size.toLong()).toInt()
        val pageRows = if (from >= rows.size) emptyList() else rows.subList(from, to)
        // MID / SPUID 只补当前页，避免对上百万行的罗盘表整体聚合
        val enriched = enrichProductIds(pageRows)

        val warnCount = rows.count { it.warningItems.isNotEmpty() }
        return mapOf(
            "total" to total,
            "warnCount" to warnCount,
            "records" to enriched
        )
    }

    /** 按筛选条件装配全量行（未排序、未分页） */
    private fun collectRows(
        osns: List<String>?,
        msns: List<String>?,
        category: List<String>?,
        warnOnly: Boolean,
        online: Int? = null,
        salesAmountMin: BigDecimal? = null,
        salesAmountMax: BigDecimal? = null,
        styleSalesAmountMin: BigDecimal? = null,
        styleSalesAmountMax: BigDecimal? = null,
        remark: String? = null,
        priceLevel: Int? = null,
        priceMin: BigDecimal? = null,
        priceMax: BigDecimal? = null,
        warningCodes: List<String>? = null,
        /** 「查看成本」权限：false 时不下发成本与其倍率 */
        showCostPrice: Boolean = true,
        /** 「查看底价」权限：false 时不下发底价与其倍率 */
        showFloorPrice: Boolean = true,
        /** 不参与活动等级：选中任一等级未参与即命中 */
        notJoinLevels: List<Int>? = null
    ): List<VipPricePlanVO> {
        val osnFilter = osns.orEmpty().mapNotNull { it.trim().takeIf(String::isNotEmpty) }.toSet()
        val msnFilter = msns.orEmpty().mapNotNull { it.trim().takeIf(String::isNotEmpty) }.toSet()
        val categoryFilter = category.orEmpty().mapNotNull { it.trim().takeIf(String::isNotEmpty) }.toSet()

        val skus = skuMapper.selectList(
            QueryWrapper<ProductSkuEntity>().select("osn", "msn", "color", "product_code", "status")
        )
        val skuByMsn = skus.groupBy { it.msn ?: "" }.mapValues { (_, v) -> v.first() }
        // 款式在线：该款任意一个尺码（货号）在线即视为在线
        val onlineOsns = skus.filter { it.status == 1 }.map { it.osn }.toSet()

        val products = productMapper.selectList(
            QueryWrapper<com.soofashion.mpts.module.product.entity.ProductEntity>()
                .select("osn", "name", "sale_price", "category")
        ).associateBy { it.osn }

        val benchmarks = benchmarkMapper.selectList(QueryWrapper())
        val plans = planMapper.selectList(QueryWrapper())
        val planByMsn = plans.associateBy { it.msn }
        val benchByMsn = benchmarks.groupBy { it.msn }

        // 以「商品列表」的商品为准：先取商品表里的款，再取这些款在 product_sku 里的全部货号，
        // 价格体系/对标价只是补充列，没有导入过的货号同样出现在列表里（各档为空、可编辑）
        var candidate = skus.mapNotNull { sku ->
            val osn = sku.osn ?: ""
            val msn = sku.msn?.trim().orEmpty()
            if (msn.isNotEmpty() && products.containsKey(osn)) msn else null
        }.toMutableSet()
        // 兜底：有价格体系/对标价、但 product_sku 里查不到该货号时，按款号判断是否属于商品列表
        (benchByMsn.keys + planByMsn.keys).forEach { msn ->
            val osn = skuByMsn[msn]?.osn ?: benchByMsn[msn]?.firstOrNull()?.osn
                ?: planByMsn[msn]?.osn ?: ""
            if (osn.isNotBlank() && products.containsKey(osn)) candidate += msn
        }
        if (msnFilter.isNotEmpty()) candidate = candidate.filter { it in msnFilter }.toMutableSet()
        if (osnFilter.isNotEmpty() || categoryFilter.isNotEmpty() || online != null) {
            candidate = candidate.filter { msn ->
                val osn = skuByMsn[msn]?.osn ?: benchByMsn[msn]?.firstOrNull()?.osn
                    ?: planByMsn[msn]?.osn ?: ""
                (osnFilter.isEmpty() || osn in osnFilter) &&
                    (categoryFilter.isEmpty() || products[osn]?.category in categoryFilter) &&
                    (online == null || (osn in onlineOsns) == (online == 1))
            }.toMutableSet()
        }

        var rows = buildRows(candidate.toList(), benchByMsn, planByMsn, skuByMsn, products, loadSales7d())
        // 款维度：款最高色销售额（排序用）与款销售额合计（「到款销售额」筛选用）
        val styleMaxSales = rows.groupBy { it.osn }
            .filterKeys { it.isNotBlank() }
            .mapValues { (_, group) -> group.mapNotNull { it.salesAmount7d }.maxOrNull() }
        val styleSalesSum = rows.groupBy { it.osn }
            .filterKeys { it.isNotBlank() }
            .mapValues { (_, group) -> group.mapNotNull { it.salesAmount7d }.fold(BigDecimal.ZERO) { a, b -> a + b } }
        rows = rows.map { row ->
            row.copy(
                styleMaxSales7d = styleMaxSales[row.osn] ?: row.salesAmount7d,
                styleSalesAmount7d = styleSalesSum[row.osn] ?: row.salesAmount7d
            )
        }
        // 销售额范围：到色（货号）与到款（款合计），只填最小值/最大值也可以
        if (salesAmountMin != null || salesAmountMax != null) {
            rows = rows.filter { row ->
                val v = row.salesAmount7d ?: BigDecimal.ZERO
                (salesAmountMin == null || v >= salesAmountMin) &&
                    (salesAmountMax == null || v <= salesAmountMax)
            }
        }
        if (styleSalesAmountMin != null || styleSalesAmountMax != null) {
            rows = rows.filter { row ->
                val v = row.styleSalesAmount7d ?: BigDecimal.ZERO
                (styleSalesAmountMin == null || v >= styleSalesAmountMin) &&
                    (styleSalesAmountMax == null || v <= styleSalesAmountMax)
            }
        }
        // 活动价格筛选：指定等级（不选等级时任一档命中即可）+ 价格区间（上下限都可为空）
        if (priceLevel != null || priceMin != null || priceMax != null) {
            rows = rows.filter { row ->
                val values = if (priceLevel != null) {
                    listOfNotNull(priceOfLevel(row, priceLevel))
                } else {
                    (VipPriceLevels.DAILY..VipPriceLevels.SPECIAL).mapNotNull { priceOfLevel(row, it) }
                }
                values.any { v ->
                    (priceMin == null || v >= priceMin) && (priceMax == null || v <= priceMax)
                }
            }
        }
        // 不参与活动等级：选中任一等级该货号没有价格，即视为命中
        val notJoin = notJoinLevels.orEmpty()
            .filter { it in VipPriceLevels.DAILY..VipPriceLevels.SPECIAL }
            .distinct()
        if (notJoin.isNotEmpty()) {
            rows = rows.filter { row -> notJoin.any { priceOfLevel(row, it) == null } }
        }
        // 警示不在这里现算：读编辑/导入时落库的记录，删除过的不会自己长回来
        rows = attachWarnings(rows)
        // 备注模糊筛选
        val remarkKeyword = remark?.trim().orEmpty()
        if (remarkKeyword.isNotEmpty()) {
            rows = rows.filter { it.remark.contains(remarkKeyword, ignoreCase = true) }
        }
        // 警示类型筛选（只看含指定警示的行）
        val codeFilter = warningCodes.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        if (codeFilter.isNotEmpty()) {
            rows = rows.filter { row -> row.warningItems.any { it.code in codeFilter } }
        }
        // 无成本 / 底价权限：对应字段、倍率与警示一并脱敏，页面其余部分照常返回
        if (!showCostPrice || !showFloorPrice) rows = maskCostAndFloor(rows, showCostPrice, showFloorPrice)
        // 「只看有警示」按落库的警示记录判断（不现算，删掉的不会算回来）
        if (warnOnly) rows = rows.filter { it.warningItems.isNotEmpty() }
        return rows
    }

    /** 无成本 / 底价权限时的脱敏：对应字段、倍率及其警示单独隐藏 */
    private fun maskCostAndFloor(
        rows: List<VipPricePlanVO>,
        showCostPrice: Boolean,
        showFloorPrice: Boolean
    ): List<VipPricePlanVO> {
        val hiddenCodes = buildSet {
            if (!showCostPrice) add(WARN_COST_RATIO)
            if (!showFloorPrice) add(WARN_FLOOR_RATIO)
        }
        return rows.map { row ->
            row.copy(
                costPrice = if (showCostPrice) row.costPrice else null,
                floorPrice = if (showFloorPrice) row.floorPrice else null,
                levelRatios = row.levelRatios.map {
                    it.copy(
                        costRatio = if (showCostPrice) it.costRatio else null,
                        floorRatio = if (showFloorPrice) it.floorRatio else null
                    )
                },
                costRatioLevels = if (showCostPrice) row.costRatioLevels else emptyList(),
                floorRatioLevels = if (showFloorPrice) row.floorRatioLevels else emptyList(),
                warnings = row.warnings.filterNot { it in hiddenCodes },
                warningItems = row.warningItems.filterNot { it.code in hiddenCodes }
            )
        }
    }

    /** 把落库的警示挂到行上（一次批量查询，按货号分组） */
    private fun attachWarnings(rows: List<VipPricePlanVO>): List<VipPricePlanVO> {
        if (rows.isEmpty()) return rows
        val byMsn = mutableMapOf<String, MutableList<VipPriceWarningVO>>()
        rows.map { it.msn }.filter { it.isNotBlank() }.distinct().chunked(500).forEach { chunk ->
            warningMapper.selectList(
                QueryWrapper<VipPricePlanWarningEntity>().`in`("msn", chunk).orderByAsc("id")
            ).forEach { warning ->
                byMsn.getOrPut(warning.msn) { mutableListOf() } += VipPriceWarningVO(
                    id = warning.id ?: 0,
                    code = warning.code,
                    detail = warning.detail,
                    levels = warning.levels.split(',')
                        .mapNotNull { it.trim().toIntOrNull() }
                )
            }
        }
        return rows.map { row ->
            val items = byMsn[row.msn].orEmpty()
            row.copy(warnings = items.map { it.code }, warningItems = items)
        }
    }

    /**
     * 重算并落库警示（编辑/导入价格体系后调用）
     *
     * 同款「同款不同价」判断依赖整款，所以把这些货号所在款的全部货号一起重算。
     */
    private fun recalcWarnings(msns: Collection<String>, operator: String = "system"): Int {
        val targets = msns.filter { it.isNotBlank() }.distinct()
        if (targets.isEmpty()) return 0
        val skuRows = skuMapper.selectList(
            QueryWrapper<ProductSkuEntity>()
                .select("osn", "msn", "color", "product_code", "status")
                .`in`("msn", targets)
        )
        val osns = skuRows.map { it.osn }.filter { it.isNotBlank() }.distinct()
        val styleMsns = if (osns.isEmpty()) emptyList() else skuMapper.selectList(
            QueryWrapper<ProductSkuEntity>()
                .select("osn", "msn", "color", "product_code", "status")
                .`in`("osn", osns)
        ).mapNotNull { it.msn }
        val all = (targets + styleMsns).filter { it.isNotBlank() }.distinct()
        if (all.isEmpty()) return 0

        val skuByMsn = skuMapper.selectList(
            QueryWrapper<ProductSkuEntity>()
                .select("osn", "msn", "color", "product_code", "status")
                .`in`("msn", all)
        ).groupBy { it.msn ?: "" }.mapValues { (_, v) -> v.first() }
        val benchmarks = benchmarkMapper.selectList(
            QueryWrapper<VipPriceBenchmarkEntity>().`in`("msn", all)
        ).groupBy { it.msn }
        val plans = planMapper.selectList(
            QueryWrapper<VipPricePlanEntity>().`in`("msn", all)
        ).associateBy { it.msn }
        val products = productMapper.selectList(
            QueryWrapper<com.soofashion.mpts.module.product.entity.ProductEntity>()
                .select("osn", "name", "sale_price", "category")
                .`in`("osn", osns.ifEmpty { listOf("") })
        ).associateBy { it.osn }

        val rows = buildRows(all, benchmarks, plans, skuByMsn, products)
        val entities = warningEntities(rows, operator)

        warningMapper.delete(QueryWrapper<VipPricePlanWarningEntity>().`in`("msn", all))
        entities.forEach { warningMapper.insert(it) }
        log.info("重算价格体系警示：{} 个货号，生成 {} 条", all.size, entities.size)
        return all.size
    }

    /** 手动重建警示：直接按货号重算（前端「勾选」场景） */
    fun recalcWarningsByMsns(msns: Collection<String>, operator: String): Int =
        recalcWarnings(msns, operator)

    /** 手动重建警示：先按当前筛选条件取出全部货号，再重算（前端「当前筛选」场景） */
    fun recalcWarningsByFilter(
        osns: List<String>? = null,
        msns: List<String>? = null,
        category: List<String>? = null,
        warnOnly: Boolean = false,
        online: Int? = null,
        salesAmountMin: BigDecimal? = null,
        salesAmountMax: BigDecimal? = null,
        styleSalesAmountMin: BigDecimal? = null,
        styleSalesAmountMax: BigDecimal? = null,
        remark: String? = null,
        priceLevel: Int? = null,
        priceMin: BigDecimal? = null,
        priceMax: BigDecimal? = null,
        warningCodes: List<String>? = null,
        operator: String
    ): Int {
        val targets = collectRows(
            osns, msns, category, warnOnly, online,
            salesAmountMin, salesAmountMax, styleSalesAmountMin, styleSalesAmountMax, remark,
            priceLevel, priceMin, priceMax, warningCodes
        ).map { it.msn }.distinct()
        return recalcWarnings(targets, operator)
    }

    /** 把行上的警示编码/等级转成落库实体（NO_BASE 属于数据缺失，不落库） */
    private fun warningEntities(
        rows: List<VipPricePlanVO>,
        operator: String
    ): List<VipPricePlanWarningEntity> {
        val now = LocalDateTime.now()
        val entities = mutableListOf<VipPricePlanWarningEntity>()
        rows.forEach { row ->
            fun add(code: String, levels: List<Int>) {
                if (code == WARN_NO_BASE) return
                val names = levels.map { VipPriceLevels.NAMES[it] ?: it.toString() }
                entities += VipPricePlanWarningEntity(
                    msn = row.msn,
                    osn = row.osn,
                    code = code,
                    detail = if (names.isEmpty()) "" else names.joinToString("、"),
                    levels = levels.joinToString(","),
                    createTime = now,
                    creator = operator
                )
            }
            if (WARN_OVER_BENCHMARK in row.warnings) add(WARN_OVER_BENCHMARK, row.overLevels)
            if (WARN_GAP in row.warnings) add(WARN_GAP, row.gapLevels)
            if (WARN_COST_RATIO in row.warnings) add(WARN_COST_RATIO, row.costRatioLevels)
            if (WARN_FLOOR_RATIO in row.warnings) add(WARN_FLOOR_RATIO, row.floorRatioLevels)
            if (WARN_STYLE_DIFF in row.warnings) add(WARN_STYLE_DIFF, row.styleDiffLevels)
        }
        return entities
    }

    /** 删除一条警示（手动确认处理完后不再提示） */
    fun deleteWarning(id: Long) {
        warningMapper.deleteById(id)
    }

    /** 批量删除警示（勾选多行时一次清掉），返回实际删除条数 */
    fun deleteWarnings(ids: Collection<Long>): Int {
        val distinct = ids.filter { it > 0 }.distinct()
        if (distinct.isEmpty()) return 0
        return warningMapper.deleteBatchIds(distinct)
    }

    /** 给当前页补 MID（商品ID）与 SPUID */
    private fun enrichProductIds(rows: List<VipPricePlanVO>): List<VipPricePlanVO> {
        if (rows.isEmpty()) return rows
        val msns = rows.map { it.msn }.filter { it.isNotBlank() }.distinct()
        if (msns.isEmpty()) return rows
        val idByMsn = try {
            salesMapper.selectMsnProductIds(msns).associateBy { it.msn }
        } catch (e: Exception) {
            log.warn("补 MID/SPUID 失败：{}", e.message)
            return rows
        }
        return rows.map { row ->
            val hit = idByMsn[row.msn]
            row.copy(
                mid = row.mid?.takeIf { it.isNotBlank() } ?: hit?.mid?.takeIf { it.isNotBlank() },
                spuId = row.spuId?.takeIf { it.isNotBlank() } ?: hit?.spu?.takeIf { it.isNotBlank() },
                productUrl = row.productUrl?.takeIf { it.isNotBlank() }
                    ?: hit?.productUrl?.takeIf { it.isNotBlank() }
            )
        }
    }

    // ====================== 报名表导出 ======================

    /**
     * 导出唯品会报名表（专享价 / 优享降 / 快抢价）
     *
     * - 只导出价格体系里已有该等级价格的货号；
     * - 专享价：一个色（货号）一行，D = 唯品价 - 目标专享价（立减金额）；
     * - 优享降：一个色一行，D = 专享价价格等级价 - 目标优享降后价（立减金额）；
     * - 快抢价：同款同价 → 一款一行（只填 SPUID）；同款多价 → 一个尺码一行（填 SPUID + 尺码ID）。
     */
    fun exportReport(
        type: String,
        level: Int,
        subLevel: Int?,
        osns: List<String>?,
        msns: List<String>?,
        category: List<String>?,
        warnOnly: Boolean,
        online: Int? = null,
        salesAmountMin: BigDecimal? = null,
        salesAmountMax: BigDecimal? = null,
        styleSalesAmountMin: BigDecimal? = null,
        styleSalesAmountMax: BigDecimal? = null,
        remark: String? = null
    ): ProductPriceTemplateFile {
        val rows = enrichProductIdsBatch(
            collectRows(
                osns, msns, category, warnOnly, online,
                salesAmountMin, salesAmountMax, styleSalesAmountMin, styleSalesAmountMax, remark
            ).sortedWith(compareBy({ it.osn }, { it.msn }))
        )
        val stamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmm")
            .format(LocalDateTime.now())
        return when (type.lowercase()) {
            REPORT_PREFER -> ProductPriceTemplateFile(
                "商品导入模板(专享价)-$stamp.xlsx",
                preferData(rows, level).let { fillTemplate(TEMPLATE_PREFER, it) }
            )

            REPORT_ENJOY -> ProductPriceTemplateFile(
                "商品导入模板(优享降)-$stamp.xlsx",
                enjoyData(rows, level, subLevel ?: VipPriceLevels.PLATINUM)
                    .let { fillTemplate(TEMPLATE_ENJOY, it) }
            )

            REPORT_RUSH -> ProductPriceTemplateFile(
                "快抢一体化-批量导入SKU价格_子计划-$stamp.xlsx",
                rushData(rows, level).let { fillTemplate(TEMPLATE_RUSH, it) }
            )

            else -> throw IllegalArgumentException("不支持的报名表类型：$type")
        }
    }

    /** 导出款式价格体系（当前筛选范围，勾选/全部通用） */
    fun exportPrices(
        osns: List<String>?,
        msns: List<String>?,
        category: List<String>?,
        warnOnly: Boolean,
        online: Int? = null,
        salesAmountMin: BigDecimal? = null,
        salesAmountMax: BigDecimal? = null,
        styleSalesAmountMin: BigDecimal? = null,
        styleSalesAmountMax: BigDecimal? = null,
        remark: String? = null,
        sortBy: String? = null,
        sortOrder: String? = null,
        priceLevel: Int? = null,
        priceMin: BigDecimal? = null,
        priceMax: BigDecimal? = null,
        warningCodes: List<String>? = null,
        showCostPrice: Boolean = true,
        showFloorPrice: Boolean = true
    ): ProductPriceTemplateFile {
        val rows = enrichProductIdsBatch(
            sortRows(
                collectRows(
                    osns, msns, category, warnOnly, online,
                    salesAmountMin, salesAmountMax, styleSalesAmountMin, styleSalesAmountMax, remark,
                    priceLevel, priceMin, priceMax, warningCodes, showCostPrice, showFloorPrice
                ),
                sortBy, sortOrder
            )
        )
        val data = rows.map { row ->
            listOf<Any?>(
                row.osn,
                row.spuId,
                row.msn,
                row.mid,
                row.category,
                row.color,
                row.salePrice,
                row.dailyPrice,
                row.goldPrice,
                row.platinumPrice,
                row.superPlatinumPrice,
                row.specialPrice,
                if (showCostPrice) row.costPrice else null,
                if (showFloorPrice) row.floorPrice else null,
                row.salesQty7d,
                row.salesAmount7d,
                row.styleMaxSales7d
            )
        }
        val stamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmm")
            .format(LocalDateTime.now())
        return ProductPriceTemplateFile("款式价格体系-$stamp.xlsx", buildXlsx(PRICE_HEADERS, data))
    }

    /** 专享价：A=商品MID，C=2（立减），D=唯品价-目标专享价，E=2（1-扣点） */
    private fun preferData(rows: List<VipPricePlanVO>, level: Int): List<List<Any?>> = rows.mapNotNull { row ->
        val mid = row.mid?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val sale = row.salePrice ?: return@mapNotNull null
        val target = priceOfLevel(row, level) ?: return@mapNotNull null
        val discount = sale - target
        if (discount <= BigDecimal.ZERO) return@mapNotNull null
        listOf<Any?>(mid, null, 2, VipPriceLevels.roundYuan(discount), 2, null, null)
    }

    /** 优享降：A=商品MID，C=2（立减），D=专享价-目标优享降后价，E=2 */
    private fun enjoyData(
        rows: List<VipPricePlanVO>,
        level: Int,
        subLevel: Int
    ): List<List<Any?>> = rows.mapNotNull { row ->
        val mid = row.mid?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val base = priceOfLevel(row, subLevel) ?: return@mapNotNull null
        val target = priceOfLevel(row, level) ?: return@mapNotNull null
        val discount = base - target
        if (discount <= BigDecimal.ZERO) return@mapNotNull null
        listOf<Any?>(mid, null, 2, VipPriceLevels.roundYuan(discount), 2, null, null)
    }

    /**
     * 快抢价：B=SPUID，D=目标价格等级活动价，E=是，F=1500，G=10
     *
     * 同款（款号）内只出现一个价格时一款一行，尺码ID留空；出现多个价格时按尺码拆行，
     * C=尺码ID（product_sku.sku_id）。
     */
    private fun rushData(rows: List<VipPricePlanVO>, level: Int): List<List<Any?>> {
        val priced = rows.mapNotNull { row ->
            val price = priceOfLevel(row, level) ?: return@mapNotNull null
            row to price
        }
        if (priced.isEmpty()) return emptyList()

        val skuByMsn = loadSkuSizes(priced.map { it.first.msn }.distinct())
        val data = mutableListOf<List<Any?>>()
        priced.groupBy { it.first.osn }.values.forEach { group ->
            val spu = group.firstNotNullOfOrNull { it.first.spuId?.takeIf { id -> id.isNotBlank() } }
            val prices = group.map { it.second }.distinct()
            if (spu == null) return@forEach
            if (prices.size == 1) {
                data += listOf<Any?>(null, spu, null, prices.first(), "是", 1500, 10, null, null)
                return@forEach
            }
            group.forEach { (row, price) ->
                val sizes = skuByMsn[row.msn].orEmpty()
                if (sizes.isEmpty()) {
                    // 查不到尺码时退化为一行，尺码ID留空，至少不丢价格
                    data += listOf<Any?>(null, spu, null, price, "是", 1500, 10, null, null)
                } else {
                    sizes.forEach { sku ->
                        data += listOf<Any?>(null, spu, sku.skuId, price, "是", 1500, 10, null, null)
                    }
                }
            }
        }
        return data
    }

    /** 按货号取尺码清单（尺码ID 取 product_sku.sku_id） */
    private fun loadSkuSizes(msns: List<String>): Map<String, List<ProductSkuEntity>> {
        if (msns.isEmpty()) return emptyMap()
        val result = mutableMapOf<String, MutableList<ProductSkuEntity>>()
        msns.chunked(300).forEach { chunk ->
            skuMapper.selectList(
                QueryWrapper<ProductSkuEntity>()
                    .select("msn", "sku_id", "barcode", "size", "color")
                    .`in`("msn", chunk)
            ).forEach { sku ->
                val key = sku.msn ?: ""
                result.getOrPut(key) { mutableListOf() }.add(sku)
            }
        }
        return result
    }

    /**
     * 直接复制官方模板并在数据区覆盖写入，保留模板原有表头、列宽与样式。
     *
     * 模板里只有表头行，不新建工作簿、不改表头。
     */
    private fun fillTemplate(resource: String, data: List<List<Any?>>): ByteArray {
        val bytes = javaClass.getResourceAsStream("/report-templates/$resource")?.use { it.readBytes() }
            ?: throw IllegalStateException("缺少报名表模板：$resource")
        XSSFWorkbook(bytes.inputStream()).use { wb ->
            val sheet = wb.getSheetAt(0)
            for (index in sheet.lastRowNum downTo 1) {
                sheet.getRow(index)?.let { sheet.removeRow(it) }
            }
            data.forEachIndexed { rowIndex, values ->
                val row = sheet.createRow(rowIndex + 1)
                values.forEachIndexed { col, value ->
                    if (value == null) return@forEachIndexed
                    val cell = row.createCell(col)
                    when (value) {
                        is Int -> cell.setCellValue(value.toDouble())
                        is Long -> cell.setCellValue(value.toDouble())
                        is BigDecimal -> cell.setCellValue(value.toDouble())
                        else -> cell.setCellValue(value.toString())
                    }
                }
            }
            ByteArrayOutputStream().use { out ->
                wb.write(out)
                return out.toByteArray()
            }
        }
    }

    /** 全量补 MID / SPUID（分批 IN，避免一次传入上千个货号） */
    private fun enrichProductIdsBatch(rows: List<VipPricePlanVO>): List<VipPricePlanVO> {
        if (rows.isEmpty()) return rows
        val msns = rows.map { it.msn }.filter { it.isNotBlank() }.distinct()
        val idByMsn = try {
            msns.chunked(300)
                .flatMap { salesMapper.selectMsnProductIds(it) }
                .associateBy { it.msn }
        } catch (e: Exception) {
            log.warn("批量补 MID/SPUID 失败：{}", e.message)
            return rows
        }
        return rows.map { row ->
            val hit = idByMsn[row.msn]
            row.copy(
                mid = row.mid?.takeIf { it.isNotBlank() } ?: hit?.mid?.takeIf { it.isNotBlank() },
                spuId = row.spuId?.takeIf { it.isNotBlank() } ?: hit?.spu?.takeIf { it.isNotBlank() },
                productUrl = row.productUrl?.takeIf { it.isNotBlank() }
                    ?: hit?.productUrl?.takeIf { it.isNotBlank() }
            )
        }
    }

    private fun buildXlsx(headers: List<String>, data: List<List<Any?>>): ByteArray {
        XSSFWorkbook().use { wb ->
            val sheet = wb.createSheet("Sheet1")
            val head = sheet.createRow(0)
            headers.forEachIndexed { index, title -> head.createCell(index).setCellValue(title) }
            data.forEachIndexed { rowIndex, values ->
                val row = sheet.createRow(rowIndex + 1)
                values.forEachIndexed { col, value ->
                    val cell = row.createCell(col)
                    when (value) {
                        null -> Unit
                        is Int -> cell.setCellValue(value.toDouble())
                        is Long -> cell.setCellValue(value.toDouble())
                        is BigDecimal -> cell.setCellValue(value.toDouble())
                        else -> cell.setCellValue(value.toString())
                    }
                }
            }
            ByteArrayOutputStream().use { out ->
                wb.write(out)
                return out.toByteArray()
            }
        }
    }

    /** 近 7 天货号销售（罗盘最新统计日为锚点），无数据时返回空表 */    private fun loadSales7d(): Map<String, VipPriceSalesRow> {
        return try {
            val end = salesMapper.selectLatestDate() ?: return emptyMap()
            salesMapper.selectMsnSales(end.minusDays(6), end).associateBy { it.msn }
        } catch (e: Exception) {
            log.warn("加载近7天销售失败：{}", e.message)
            emptyMap()
        }
    }

    /**
     * 服务端排序
     *
     * 支持字段：osn / msn / category / salePrice / 五档价格 / costPrice / floorPrice /
     * salesQty7d / salesAmount7d / styleMaxSales7d；默认按近7天款最高色销售额倒序，
     * 同款各色因此聚在一起相邻显示。空值始终排在最后。
     */
    private fun sortRows(
        rows: List<VipPricePlanVO>,
        sortBy: String?,
        sortOrder: String?
    ): List<VipPricePlanVO> {
        val requested = sortBy?.trim().orEmpty()
        val field = if (requested in SORT_FIELDS) requested else SORT_STYLE_MAX_SALES
        val desc = !sortOrder.equals("ascending", true) && !sortOrder.equals("asc", true)
        // 先按款号、货号稳定排序，作为同值时的次序
        val base = rows.sortedWith(compareBy({ it.osn }, { it.msn }))
        val keyed = base.map { it to sortKeyOf(it, field) }
        val present = keyed.filter { it.second != null }
        val missing = keyed.filter { it.second == null }
        // 默认排序：先按款最高色销售额，再按该色近 7 天销售额；款号把同款各行聚在一起
        val defaultOrder = field == SORT_STYLE_MAX_SALES
        val sorted = present.sortedWith { a, b ->
            var c = a.second!!.compareTo(b.second!!)
            if (c == 0 && defaultOrder) {
                c = compareValues(
                    a.first.salesAmount7d ?: BigDecimal.valueOf(-1),
                    b.first.salesAmount7d ?: BigDecimal.valueOf(-1)
                )
            }
            if (desc) -c else c
        }
        return (sorted + missing).map { it.first }
    }

    private fun sortKeyOf(row: VipPricePlanVO, field: String): Comparable<Any>? = when (field) {
        SORT_OSN -> row.osn
        SORT_MSN -> row.msn
        SORT_CATEGORY -> row.category
        SORT_SALE_PRICE -> row.salePrice
        SORT_DAILY -> row.dailyPrice
        SORT_GOLD -> row.goldPrice
        SORT_PLATINUM -> row.platinumPrice
        SORT_SUPER -> row.superPlatinumPrice
        SORT_SPECIAL -> row.specialPrice
        SORT_COST -> row.costPrice
        SORT_FLOOR -> row.floorPrice
        SORT_QTY_7D -> row.salesQty7d
        SORT_AMOUNT_7D -> row.salesAmount7d
        else -> row.styleMaxSales7d
    }?.let { it as Comparable<Any> }

    /** 三级品类下拉选项 */
    fun categories(): List<String> = productMapper.selectList(
        QueryWrapper<com.soofashion.mpts.module.product.entity.ProductEntity>()
            .select("category")
            .isNotNull("category")
            .ne("category", "")
            .groupBy("category")
            .orderByAsc("category")
    ).mapNotNull { if (it.category.isBlank()) null else it.category }.distinct()

    /** 关键词命中商品名时，按货号反查款号 */
    private fun skuOsnOf(msn: String): String? = skuMapper.selectList(
        QueryWrapper<ProductSkuEntity>().select("osn", "msn").eq("msn", msn)
    ).firstOrNull()?.osn

    /**
     * 更新某一档价格；若更高等级价格因档差不达标，则自动下调（更高等级为空则保持为空）
     */
    @Transactional
    fun updatePrice(msn: String, level: Int, price: BigDecimal?, operator: String = "system"): VipPricePlanVO =
        updatePrices(msn, mapOf(level to price), null, operator)

    /**
     * 一次性保存五档价格（弹窗编辑）：保存后从日常档往上做档差收敛，
     * 更高等级价格为空则保持为空。
     */
    @Transactional
    fun updatePrices(
        msn: String,
        prices: Map<Int, BigDecimal?>,
        targets: List<String>? = null,
        operator: String = "system"
    ): VipPricePlanVO {
        prices.keys.forEach { level ->
            require(level in VipPriceLevels.DAILY..VipPriceLevels.SPECIAL) { "价格等级不合法" }
        }
        prices.values.forEach { price ->
            if (price != null && price < BigDecimal.ZERO) error("价格不能为负数")
        }

        // 主货号 + 勾选的同款其他颜色，一起写入同样的价格
        val rawMsns = (listOf(msn) + targets.orEmpty())
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val osnRows = skuMapper.selectList(
            QueryWrapper<ProductSkuEntity>().select("osn", "msn").`in`("msn", rawMsns)
        ).associate { (it.msn ?: "") to (it.osn ?: "") }
        // 只管理「商品列表」里已有的商品：款号不在 product 表的货号一律不接收
        val listedOsns = productMapper.selectList(
            QueryWrapper<com.soofashion.mpts.module.product.entity.ProductEntity>().select("osn")
        ).mapNotNull { it.osn }.toSet()
        val mainOsn = osnRows[msn].orEmpty()
        require(mainOsn.isNotEmpty() && mainOsn in listedOsns) { "该货号不在商品列表中，无法维护价格" }
        // 五档价格都不能超过唯品价（商品销售价）
        val salePrice = productMapper.selectOne(
            QueryWrapper<com.soofashion.mpts.module.product.entity.ProductEntity>()
                .select("sale_price").eq("osn", mainOsn)
        )?.salePrice
        if (salePrice != null && salePrice > BigDecimal.ZERO) {
            val over = prices.filter { (_, price) -> price != null && price > salePrice }
            if (over.isNotEmpty()) {
                val detail = over.entries.joinToString("、") { (level, price) ->
                    "${VipPriceLevels.NAMES[level] ?: level} ¥${price!!.toPlainString()}"
                }
                error("各价格段不能超过唯品价 ¥${salePrice.toPlainString()}：$detail")
            }
        }
        val allMsns = rawMsns.filter { target ->
            val osn = osnRows[target].orEmpty()
            osn.isNotEmpty() && osn in listedOsns
        }
        val existingByMsn = planMapper.selectList(
            QueryWrapper<VipPricePlanEntity>().`in`("msn", allMsns)
        ).associateBy { it.msn }

        allMsns.forEach { target ->
            val plan = existingByMsn[target] ?: VipPricePlanEntity(
                msn = target,
                osn = osnRows[target].orEmpty(),
                creator = operator,
                createTime = LocalDateTime.now()
            )
            prices.forEach { (level, price) ->
                plan.setPriceOf(level, price?.let { VipPriceLevels.scale(it) })
            }
            convergeGap(plan)
            plan.updateTime = LocalDateTime.now()
            plan.creator = operator
            val exists = existingByMsn[target] != null
            if (!exists) planMapper.insert(plan) else planMapper.updateById(plan)
        }

        recalcWarnings(allMsns, operator)

        return buildSingleRow(msn).let { attachWarnings(listOf(it)).first() }
    }

    /** 组装单个货号的行（编辑保存后返回给前端） */
    private fun buildSingleRow(msn: String): VipPricePlanVO {
        val sku = skuMapper.selectList(
            QueryWrapper<ProductSkuEntity>().select("osn", "msn", "color", "product_code").eq("msn", msn)
        ).firstOrNull()
        val skuByMsn = mapOf(msn to (sku ?: ProductSkuEntity().apply { this.msn = msn }))
        val bench = benchmarkMapper.selectList(QueryWrapper<VipPriceBenchmarkEntity>().eq("msn", msn))
        val plan = planMapper.selectList(QueryWrapper<VipPricePlanEntity>().eq("msn", msn))
        val product = sku?.osn?.let { osn ->
            productMapper.selectList(
                QueryWrapper<com.soofashion.mpts.module.product.entity.ProductEntity>()
                    .select("osn", "name", "sale_price", "category").eq("osn", osn)
            ).firstOrNull()
        }
        return buildRows(
            listOf(msn),
            mapOf(msn to bench),
            plan.associateBy { it.msn },
            skuByMsn,
            listOfNotNull(product).associateBy { it.osn }
        ).first()
    }

    /** 保存备注（只改备注，不动价格；该货号还没有价格行时补一条空价格行） */
    @Transactional
    fun updateRemark(msn: String, remark: String, operator: String = "system"): String {
        val text = remark.trim().take(255)
        val existing = planMapper.selectList(QueryWrapper<VipPricePlanEntity>().eq("msn", msn)).firstOrNull()
        if (existing == null) {
            val osn = skuOsnOf(msn).orEmpty()
            require(osn.isNotBlank()) { "商品列表里没有该货号，不能添加备注" }
            planMapper.insert(
                VipPricePlanEntity(
                    msn = msn,
                    osn = osn,
                    remark = text,
                    createTime = LocalDateTime.now(),
                    updateTime = LocalDateTime.now(),
                    creator = operator
                )
            )
        } else {
            // 用 UpdateWrapper 只更新备注，避免实体里价格字段的 ALWAYS 策略把价格清空
            planMapper.update(
                null,
                com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<VipPricePlanEntity>()
                    .eq("msn", msn)
                    .set("remark", text)
                    .set("update_time", LocalDateTime.now())
            )
        }
        return text
    }

    /** 备注自动完成候选：按关键字模糊匹配已有备注，实时刷新 */
    fun remarkOptions(keyword: String?, limit: Int = 20): List<String> {
        val kw = keyword?.trim().orEmpty()
        val wrapper = QueryWrapper<VipPricePlanEntity>()
            .select("remark")
            .ne("remark", "")
            .like(kw.isNotEmpty(), "remark", kw)
            .orderByDesc("update_time")
            .last("LIMIT ${limit.coerceIn(1, 50)}")
        return planMapper.selectList(wrapper).map { it.remark }.filter { it.isNotBlank() }.distinct()
    }

    /** 同款其他颜色（编辑弹窗里可选是否一起保存） */
    fun styleMsns(osn: String): List<Map<String, String>> {
        if (osn.isBlank()) return emptyList()
        val skus = skuMapper.selectList(
            QueryWrapper<ProductSkuEntity>()
                .select("osn", "msn", "color")
                .eq("osn", osn)
                .orderByAsc("msn")
        )
        return skus
            .filter { !it.msn.isNullOrBlank() }
            .distinctBy { it.msn }
            .map { mapOf("msn" to (it.msn ?: ""), "color" to (it.color ?: "")) }
    }

    /** 从日常档往上做档差收敛：高档价格超过「上一档 × 档差比例」时自动下调 */
    private fun convergeGap(plan: VipPricePlanEntity) {
        var level = VipPriceLevels.GOLD
        while (level <= VipPriceLevels.SPECIAL) {
            val upper = plan.priceOf(level - 1) ?: break
            val lower = plan.priceOf(level) ?: break
            val allowed = VipPriceLevels.floorYuan(upper * VipPriceLevels.stepFactor(level))
            if (lower > allowed) plan.setPriceOf(level, allowed)
            level++
        }
    }

    // ====================== 价格体系 Excel 导入 ======================

    /** 下载价格体系导入模板 */
    fun buildImportTemplate(): ProductPriceTemplateFile {
        XSSFWorkbook().use { workbook ->
            val headerStyle = workbook.createCellStyle().apply {
                val font = workbook.createFont().apply {
                    bold = true
                    fontHeightInPoints = 10
                }
                setFont(font)
                alignment = org.apache.poi.ss.usermodel.HorizontalAlignment.CENTER
                verticalAlignment = org.apache.poi.ss.usermodel.VerticalAlignment.CENTER
            }
            val sheet = workbook.createSheet("价格体系")
            val header = sheet.createRow(0)
            header.heightInPoints = 24f
            IMPORT_HEADERS.forEachIndexed { index, title ->
                header.createCell(index).apply {
                    setCellValue(title)
                    cellStyle = headerStyle
                }
            }
            intArrayOf(26, 16, 15, 15, 15, 18, 15).forEachIndexed { index, width ->
                sheet.setColumnWidth(index, width * 256)
            }
            sheet.createFreezePane(0, 1)

            val notes = workbook.createSheet("填写说明")
            listOf(
                "列名" to "填写说明",
                "货号" to "必填，唯品会货号；商品列表里存在该货号时自动带出款号、颜色与图片",
                "款号" to "选填，留空按货号自动匹配",
                "日常活动价" to "选填，留空表示不参加日常活动（展示时回退取商品销售价）",
                "黄金等级价" to "选填，留空表示不参加；需比日常活动价低 10% 以上",
                "白金等级价" to "选填，留空表示不参加；需比黄金等级价低 5% 以上",
                "超白金new价" to "选填，留空表示不参加；需比白金等级价低 5% 以上",
                "特批活动价" to "选填，留空表示不参加；需比超白金new价低 5% 以上",
                "说明" to "导入后按档差规则自动收敛：某档价格不满足档差时自动下调，空档不参与收敛"
            ).forEachIndexed { index, (name, note) ->
                val row = notes.createRow(index)
                row.createCell(0).setCellValue(name)
                row.createCell(1).setCellValue(note)
            }
            notes.setColumnWidth(0, 18 * 256)
            notes.setColumnWidth(1, 80 * 256)

            val out = ByteArrayOutputStream()
            workbook.write(out)
            return ProductPriceTemplateFile("唯品会价格体系导入模板.xlsx", out.toByteArray())
        }
    }

    /** 导入价格体系（货号 + 各等级价格） */
    @Transactional
    fun importPrices(file: MultipartFile, operator: String = "system"): ProductPriceImportResult {
        val fileName = file.originalFilename.orEmpty()
        val parsed = try {
            parsePriceWorkbook(file)
        } catch (e: Exception) {
            log.warn("价格体系 Excel 解析失败", e)
            return ProductPriceImportResult(success = false, message = "无法解析 Excel 文件：${e.message}")
        }
        if (parsed.errors.isNotEmpty()) {
            return ProductPriceImportResult(
                success = false,
                message = "导入失败，请修正后重试",
                totalRows = parsed.rows.size,
                errors = parsed.errors.take(50)
            )
        }
        if (parsed.rows.isEmpty()) {
            return ProductPriceImportResult(
                success = false,
                message = if (parsed.skipped > 0) "文件里 ${parsed.skipped} 行都没有填写任何价格，没有可导入的数据" else "未读取到有效数据行"
            )
        }

        val msns = parsed.rows.map { it.msn }.distinct()
        val osnByMsn = skuMapper.selectList(
            QueryWrapper<ProductSkuEntity>().select("osn", "msn").`in`("msn", msns)
        ).associate { (it.msn ?: "") to (it.osn ?: "") }
        // 只管理商品列表里已有的商品：不在商品列表（product 表无该款）的货号直接跳过
        val products = if (osnByMsn.isEmpty()) emptyMap() else productMapper.selectList(
            QueryWrapper<com.soofashion.mpts.module.product.entity.ProductEntity>()
                .select("osn", "sale_price")
                .`in`("osn", osnByMsn.values.filter { it.isNotBlank() }.distinct())
        ).associateBy { it.osn }
        val productOsns = products.keys
        val validRows = parsed.rows.filter { row ->
            val osn = osnByMsn[row.msn] ?: row.osn
            osn.isNotBlank() && osn in productOsns
        }
        val unknown = parsed.rows.size - validRows.size
        if (validRows.isEmpty()) {
            return ProductPriceImportResult(
                success = false,
                message = "文件里的货号都不在商品列表中，没有可导入的数据"
            )
        }
        // 所有价格段都不能超过唯品价（商品销售价）
        val overSaleErrors = validRows.mapNotNull { row ->
            val osn = osnByMsn[row.msn] ?: row.osn
            val salePrice = products[osn]?.salePrice ?: return@mapNotNull null
            if (salePrice <= BigDecimal.ZERO) return@mapNotNull null
            val over = row.prices.filter { (_, price) -> price != null && price > salePrice }
            if (over.isEmpty()) return@mapNotNull null
            val detail = over.entries.joinToString("、") { (level, price) ->
                "${VipPriceLevels.NAMES[level] ?: level} ¥${price!!.toPlainString()}"
            }
            "第${row.line}行：货号 ${row.msn} 的 $detail 超过唯品价 ¥${salePrice.toPlainString()}"
        }
        if (overSaleErrors.isNotEmpty()) {
            return ProductPriceImportResult(
                success = false,
                message = "有 ${overSaleErrors.size} 行价格超过唯品价，请修正后重试",
                totalRows = validRows.size,
                errors = overSaleErrors.take(50)
            )
        }
        val existing = planMapper.selectList(
            QueryWrapper<VipPricePlanEntity>().`in`("msn", validRows.map { it.msn }.distinct())
        ).associateBy { it.msn }

        val now = LocalDateTime.now()
        var inserted = 0
        var updated = 0
        validRows.forEach { row ->
            val entity = existing[row.msn] ?: VipPricePlanEntity(
                msn = row.msn,
                createTime = now
            ).also { inserted++ }
            if (existing[row.msn] != null) updated++

            entity.osn = osnByMsn[row.msn] ?: row.osn
            entity.dailyPrice = row.prices[VipPriceLevels.DAILY]
            entity.goldPrice = row.prices[VipPriceLevels.GOLD]
            entity.platinumPrice = row.prices[VipPriceLevels.PLATINUM]
            entity.superPlatinumPrice = row.prices[VipPriceLevels.SUPER_PLATINUM]
            entity.specialPrice = row.prices[VipPriceLevels.SPECIAL]
            convergeGap(entity)
            entity.updateTime = now
            entity.creator = operator

            if (entity.id == null) planMapper.insert(entity) else planMapper.updateById(entity)
        }

        // 导入完成后统一重算并落库警示
        recalcWarnings(validRows.map { it.msn }, operator)

        val skipText = if (parsed.skipped > 0) "，跳过 ${parsed.skipped} 行（未填写任何价格）" else ""
        val unknownText = if (unknown > 0) "，跳过 $unknown 行（货号不在商品列表中）" else ""
        return ProductPriceImportResult(
            success = true,
            message = "导入完成：新增 $inserted，更新 $updated$skipText$unknownText（文件：$fileName）",
            totalRows = validRows.size,
            inserted = inserted,
            updated = updated,
            skipped = parsed.skipped + unknown
        )
    }

    private data class PriceImportRow(
        val msn: String,
        val osn: String,
        val prices: Map<Int, BigDecimal?>,
        /** Excel 行号，用于报错定位 */
        val line: Int = 0
    )

    private data class ParsedPrices(
        val rows: List<PriceImportRow>,
        val errors: List<String>,
        /** 未填写任何价格而被跳过的行数 */
        val skipped: Int = 0
    )

    private fun parsePriceWorkbook(file: MultipartFile): ParsedPrices {
        val rows = mutableListOf<PriceImportRow>()
        val errors = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        var skipped = 0

        file.inputStream.use { input ->
            WorkbookFactory.create(input).use { workbook ->
                val sheet = workbook.getSheetAt(0)
                    ?: return ParsedPrices(emptyList(), listOf("Excel 中没有工作表"))
                val headerRow = sheet.getRow(sheet.firstRowNum)
                    ?: return ParsedPrices(emptyList(), listOf("Excel 缺少表头"))
                val header = mutableMapOf<String, Int>()
                for (i in 0 until headerRow.lastCellNum.toInt()) {
                    val name = cellText(headerRow.getCell(i)).trim()
                    if (name.isNotEmpty()) header[name] = i
                }
                if ("货号" !in header) {
                    return ParsedPrices(emptyList(), listOf("缺少必需列：货号"))
                }
                val levelColumns = mapOf(
                    VipPriceLevels.DAILY to "日常活动价",
                    VipPriceLevels.GOLD to "黄金等级价",
                    VipPriceLevels.PLATINUM to "白金等级价",
                    VipPriceLevels.SUPER_PLATINUM to "超白金new价",
                    VipPriceLevels.SPECIAL to "特批活动价"
                ).filterKeys { true }
                if (levelColumns.values.none { it in header }) {
                    return ParsedPrices(
                        emptyList(),
                        listOf("缺少价格列：请至少包含 ${levelColumns.values.joinToString("、")} 中的一列")
                    )
                }

                for (rowIndex in sheet.firstRowNum + 1..sheet.lastRowNum) {
                    val row = sheet.getRow(rowIndex) ?: continue
                    val rowNo = rowIndex + 1
                    val msn = cellAt(row, header["货号"]).trim()
                    if (msn.isEmpty()) continue
                    if (!seen.add(msn)) {
                        errors += "第${rowNo}行：货号 $msn 在文件中重复"
                        if (errors.size >= 50) break
                        continue
                    }

                    val prices = mutableMapOf<Int, BigDecimal?>()
                    levelColumns.forEach { (level, column) ->
                        val value = numOf(cellAt(row, header[column]))
                        if (value != null && value < BigDecimal.ZERO) {
                            errors += "第${rowNo}行：$column 不能为负数"
                        }
                        prices[level] = value?.let { VipPriceLevels.scale(it) }
                    }
                    if (prices.values.all { it == null }) {
                        // 整行没有任何价格 = 该货号不参加任何等级活动，直接跳过（不算报错）
                        skipped++
                        continue
                    }

                    rows += PriceImportRow(
                        msn = msn,
                        osn = cellAt(row, header["款号"]).trim(),
                        prices = prices,
                        line = rowNo
                    )
                    if (errors.size >= 50) break
                }
            }
        }
        return ParsedPrices(rows, errors, skipped)
    }

    // ====================== 组装行数据 ======================

    /** 组装行数据（含对标价与警示） */
    private fun buildRows(
        msns: List<String>,
        benchByMsn: Map<String, List<VipPriceBenchmarkEntity>>,
        planByMsn: Map<String, VipPricePlanEntity>,
        skuByMsn: Map<String, ProductSkuEntity>,
        products: Map<String, com.soofashion.mpts.module.product.entity.ProductEntity>,
        salesByMsn: Map<String, VipPriceSalesRow> = emptyMap()
    ): List<VipPricePlanVO> {
        if (msns.isEmpty()) return emptyList()

        val osnByMsn = msns.associateWith { msn ->
            skuByMsn[msn]?.osn
                ?: benchByMsn[msn]?.firstOrNull()?.osn
                ?: planByMsn[msn]?.osn
                ?: ""
        }
        // 图片按货号取（列表图优先该色，取不到再退回该款），不再整款共用一张
        val images = productImageService.listCoverByMsns(osnByMsn)
        val imageList = images.entries.toList()
        val rawUrls = imageList.map { it.value.url }
        val coverUrls = fileStorageService.resolveUrls(rawUrls)
        val thumbUrls = fileStorageService.thumbnailUrls(rawUrls, THUMB_WIDTH, THUMB_HEIGHT)
        val imageByMsn = imageList.mapIndexed { index, entry ->
            entry.key to (coverUrls.getOrNull(index) to thumbUrls.getOrNull(index))
        }.toMap()

        val priceRows = msnPriceMapper.selectList(
            QueryWrapper<ProductMsnPriceEntity>().`in`("msn", msns)
        ).associateBy { it.msn }

        val rows = msns.map { msn ->
            val sku = skuByMsn[msn]
            val plan = planByMsn[msn]
            val osn = sku?.osn ?: benchByMsn[msn]?.firstOrNull()?.osn ?: plan?.osn ?: ""
            val product = products[osn]
            val salePrice = product?.salePrice?.takeIf { it > BigDecimal.ZERO }
            val costPrice = priceRows[msn]?.costPrice
            val floorPrice = priceRows[msn]?.floorPrice
            val benchByLevel = benchByMsn[msn]?.associateBy { it.level ?: 0 } ?: emptyMap()

            val prices = (VipPriceLevels.DAILY..VipPriceLevels.SPECIAL).associateWith { lv ->
                val v = plan?.priceOf(lv)
                // 日常价缺省取商品销售价
                if (lv == VipPriceLevels.DAILY) v ?: salePrice else v
            }
            val base = prices[VipPriceLevels.DAILY]

            val levelRatios = (VipPriceLevels.DAILY..VipPriceLevels.SPECIAL).map { lv ->
                val price = prices[lv]
                // 日常活动没有对标价
                val bench = if (lv == VipPriceLevels.DAILY) null else benchByLevel[lv]?.benchmarkPrice
                VipPriceLevelRatio(
                    level = lv,
                    price = price,
                    benchmark = bench,
                    coefficient = benchByLevel[lv]?.coefficient,
                    costRatio = ratioOf(price, costPrice),
                    floorRatio = ratioOf(price, floorPrice)
                )
            }

            val overLevels = levelRatios.filter { r ->
                val p = r.price
                val b = r.benchmark
                p != null && b != null && p > b
            }.map { it.level }

            val gapLevels = mutableListOf<Int>()
            (VipPriceLevels.GOLD..VipPriceLevels.SPECIAL).forEach { lv ->
                val upper = prices[lv - 1] ?: return@forEach
                val lower = prices[lv] ?: return@forEach
                val allowed = VipPriceLevels.floorYuan(upper * VipPriceLevels.stepFactor(lv))
                if (lower > allowed) gapLevels += lv
            }

            val costRatioLevels = levelRatios.filter { r ->
                val p = r.price
                costPrice != null && costPrice > BigDecimal.ZERO && p != null &&
                    p < costPrice * VipPriceLevels.MIN_COST_RATIO
            }.map { it.level }
            val floorRatioLevels = levelRatios.filter { r ->
                val p = r.price
                floorPrice != null && floorPrice > BigDecimal.ZERO && p != null &&
                    p < floorPrice * VipPriceLevels.MIN_FLOOR_RATIO
            }.map { it.level }

            val warnings = mutableListOf<String>()
            if (overLevels.isNotEmpty()) warnings += WARN_OVER_BENCHMARK
            if (gapLevels.isNotEmpty()) warnings += WARN_GAP
            if (costRatioLevels.isNotEmpty()) warnings += WARN_COST_RATIO
            if (floorRatioLevels.isNotEmpty()) warnings += WARN_FLOOR_RATIO
            if (base == null) warnings += WARN_NO_BASE

            VipPricePlanVO(
                msn = msn,
                osn = osn,
                mid = sku?.productCode?.trim()?.takeIf { it.isNotEmpty() },
                color = sku?.color ?: "",
                productName = product?.name ?: "",
                category = product?.category ?: "",
                imageUrl = imageByMsn[msn]?.first,
                imageThumb = imageByMsn[msn]?.second,
                salePrice = salePrice,
                dailyPrice = prices[VipPriceLevels.DAILY],
                goldPrice = prices[VipPriceLevels.GOLD],
                platinumPrice = prices[VipPriceLevels.PLATINUM],
                superPlatinumPrice = prices[VipPriceLevels.SUPER_PLATINUM],
                specialPrice = prices[VipPriceLevels.SPECIAL],
                costPrice = costPrice,
                floorPrice = floorPrice,
                salesQty7d = salesByMsn[msn]?.salesQty ?: 0,
                salesAmount7d = salesByMsn[msn]?.salesAmount,
                levelRatios = levelRatios,
                costRatioLevels = costRatioLevels,
                floorRatioLevels = floorRatioLevels,
                warnings = warnings,
                benchmarkInfo = benchByMsn[msn]?.firstOrNull()?.let { b ->
                    VipPriceBenchmarkInfo(
                        activityId = b.activityId,
                        activityName = b.activityName,
                        activityStartTime = b.activityStartTime?.format(BENCHMARK_TIME),
                        activityEndTime = b.activityEndTime?.format(BENCHMARK_TIME),
                        activityType = b.activityType,
                        histLowTime = b.histLowTime?.format(BENCHMARK_TIME),
                        activityPrice = b.histVipPrice,
                        sourceFile = b.sourceFile
                    )
                },
                remark = plan?.remark.orEmpty()
            )
        }

        return markStyleDiff(rows)
    }

    /** 同款同等级价格不一致时给整款打标 */
    private fun markStyleDiff(rows: List<VipPricePlanVO>): List<VipPricePlanVO> {
        val byStyle = rows.groupBy { it.osn }.filterKeys { it.isNotBlank() }
        val diffLevelsByOsn = byStyle.mapValues { (_, group) ->
            if (group.size < 2) emptyList()
            else (VipPriceLevels.DAILY..VipPriceLevels.SPECIAL).filter { lv ->
                val values = group.mapNotNull { priceOfLevel(it, lv) }.distinct()
                values.size > 1
            }
        }
        val countByOsn = byStyle.mapValues { it.value.size }
        return rows.map { row ->
            val diff = diffLevelsByOsn[row.osn] ?: emptyList()
            if (diff.isEmpty()) {
                row.copy(styleMsnCount = countByOsn[row.osn] ?: 1)
            } else {
                row.copy(
                    styleMsnCount = countByOsn[row.osn] ?: 1,
                    warnings = row.warnings + WARN_STYLE_DIFF,
                    styleDiffLevels = diff
                )
            }
        }
    }

    private fun priceOfLevel(row: VipPricePlanVO, level: Int): BigDecimal? = when (level) {
        VipPriceLevels.DAILY -> row.dailyPrice
        VipPriceLevels.GOLD -> row.goldPrice
        VipPriceLevels.PLATINUM -> row.platinumPrice
        VipPriceLevels.SUPER_PLATINUM -> row.superPlatinumPrice
        VipPriceLevels.SPECIAL -> row.specialPrice
        else -> null
    }

    private fun ratioOf(base: BigDecimal?, target: BigDecimal?): BigDecimal? {
        if (base == null || target == null || target <= BigDecimal.ZERO) return null
        return base.divide(target, 2, java.math.RoundingMode.HALF_UP)
    }

    private fun numOf(text: String): BigDecimal? {
        val normalized = text.replace("￥", "").replace("¥", "").replace(",", "").trim()
        if (normalized.isEmpty() || normalized.equals("None", true)) return null
        return runCatching { BigDecimal(normalized) }.getOrNull()
    }

    private fun cellAt(row: org.apache.poi.ss.usermodel.Row, index: Int?): String {
        if (index == null || index < 0) return ""
        return cellText(row.getCell(index))
    }

    private fun cellText(cell: Cell?): String {
        if (cell == null) return ""
        return when (cell.cellType) {
            CellType.STRING -> cell.stringCellValue
            CellType.NUMERIC -> formatter.formatCellValue(cell)
            CellType.BOOLEAN -> cell.booleanCellValue.toString()
            CellType.FORMULA -> formatter.formatCellValue(cell)
            else -> ""
        }
    }
}
