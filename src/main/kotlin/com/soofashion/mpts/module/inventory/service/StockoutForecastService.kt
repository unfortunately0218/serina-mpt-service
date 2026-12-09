package com.soofashion.mpts.module.inventory.service

import com.soofashion.mpts.module.compass.dao.WarehousePrefixConfigMapper
import com.soofashion.mpts.module.inventory.dao.StockoutForecastMapper
import com.soofashion.mpts.module.inventory.dto.BarcodeStockRow
import com.soofashion.mpts.module.inventory.dto.BoxStockRow
import com.soofashion.mpts.module.inventory.dto.BranchStockRow
import com.soofashion.mpts.module.inventory.dto.InTransitRow
import com.soofashion.mpts.module.inventory.dto.InTransitSaveRequest
import com.soofashion.mpts.module.inventory.dto.JstBarcodeSalesRow
import com.soofashion.mpts.module.inventory.dto.MsnSalesRow
import com.soofashion.mpts.module.inventory.dto.ProductBarcodeRow
import com.soofashion.mpts.module.inventory.dto.StockoutBarcodeAlert
import com.soofashion.mpts.module.inventory.dto.StockoutBarcodeRow
import com.soofashion.mpts.module.inventory.dto.StockoutBarcodeView
import com.soofashion.mpts.module.inventory.dto.StockoutDashboard
import com.soofashion.mpts.module.inventory.dto.StockoutForecastExportFile
import com.soofashion.mpts.module.inventory.dto.StockoutForecastPage
import com.soofashion.mpts.module.inventory.dto.StockoutForecastSummary
import com.soofashion.mpts.module.inventory.dto.StockoutMsnRow
import com.soofashion.mpts.module.inventory.dto.StockoutPlatformSales
import com.soofashion.mpts.module.inventory.dto.StockoutSuggestDetail
import com.soofashion.mpts.module.inventory.dto.SupplierStockRow
import com.soofashion.mpts.module.inventory.dto.WarehouseOption
import com.soofashion.mpts.module.wps.dto.InTransitArrivalOption
import com.soofashion.mpts.module.product.service.ProductClearanceService
import com.soofashion.mpts.module.product.service.ProductLockService
import com.soofashion.mpts.module.product.service.ProductSalesTierService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.apache.poi.ss.usermodel.BorderStyle
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.HorizontalAlignment
import org.apache.poi.ss.usermodel.IndexedColors
import org.apache.poi.ss.usermodel.VerticalAlignment
import org.apache.poi.ss.util.CellRangeAddress
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap

/**
 * 断货预估。
 *
 * 条码以「最长货号前缀」归属到货号：条码 = 货号 + 颜色/尺码后缀。
 * 销量取聚水潭有效订单（已发货/发货中/已付款待审核），不再使用罗盘销量。
 * 分仓按唯品会货号前缀配置归类，仅考核主仓/主仓（线下款）款式；
 * 库存仍按「主仓 + 进货仓 + 天猫仓 + 云仓全国」物理仓口径，次品仓、销退仓不计入。
 *
 * 性能：预估结果是「全量重算 + 内存筛选」，因此按「销量窗口 + 分仓」缓存结果，
 * 搜索/筛选/排序/翻页只作用于缓存行，不再触发全量重算；
 * 货号目录、条码归属、主数据（图片/品类）单独缓存，只有出现新货号时才增量补查；
 * 订单/箱库存/云仓导入完成后由 [StockoutForecastCache.invalidate] 主动失效。
 */
@Service
class StockoutForecastService(
    private val mapper: StockoutForecastMapper,
    private val warehousePrefixMapper: WarehousePrefixConfigMapper,
    private val jdbcTemplate: JdbcTemplate,
    private val cache: StockoutForecastCache,
    private val productSalesTierService: ProductSalesTierService,
    private val productLockService: ProductLockService,
    private val productClearanceService: ProductClearanceService
) {

    companion object {
        const val OUT_OF_STOCK = "OUT_OF_STOCK"
        const val LOW_STOCK = "LOW_STOCK"
        const val NORMAL = "NORMAL"
        const val IGNORED = "IGNORED"
        const val ALL = "ALL"
        const val VIP_PREFIX = "VIP:"
        const val DEFAULT_LEAD_TIME_DAYS = 10
        const val UNKNOWN_SUPPLIER = "未设置供应商"

        /** 供应商筛选的「未设置」哨兵值 */
        const val FILTER_NONE = "NONE"

        /** 预估结果缓存：导入后主动失效，TTL 仅兜底外部改库 */
        private const val BUILT_TTL_MS = 60_000L

        /** 货号目录 / 条码归属 / 货期缓存 */
        private const val DIMENSION_TTL_MS = 10 * 60_000L

        /** 货号主数据（图片 / 品类）缓存 */
        private const val META_TTL_MS = 10 * 60_000L

        private const val META_CHUNK_SIZE = 500

        private val EXPORT_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

        private val MAIN_VIP_WAREHOUSES = listOf("主仓", "主仓（线下款）")
        private val MAIN_VIP_SET = MAIN_VIP_WAREHOUSES.toSet()
    }

    private val log = LoggerFactory.getLogger(StockoutForecastService::class.java)

    /**
     * 唯品会前缀分仓规则。只用于筛选款式归属，不改变库存的物理仓口径。
     */
    private data class VipRule(
        val prefix: String = "",
        val warehouseName: String = ""
    )

    private data class VipScope(
        val code: String,
        val name: String,
        val warehouseName: String?
    )

    private data class StockCell(
        var mainStock: Int = 0,
        var purchaseStock: Int = 0,
        var tmallStock: Int = 0,
        var cloudStock: Int = 0,
        /** 补货在途（金山文档导入，按所选回货时间过滤） */
        var inTransitQty: Int = 0
    ) {
        val boxStock: Int get() = mainStock + purchaseStock + tmallStock
        val total: Int get() = boxStock + cloudStock
        /** 可售库存 = 物理库存 + 在途 */
        val available: Int get() = total + inTransitQty
    }

    /** 销量明细维度：平台站点 + 店铺（唯品会、爱库存不区店铺） */
    private data class PlatformShop(
        val platform: String,
        val shopName: String
    )

    private data class SalesAgg(
        var osn: String = "",
        var productName: String = "",
        var salesQty: Long = 0,
        val byPlatform: MutableMap<PlatformShop, Long> = LinkedHashMap()
    )

    /** 货号备注与有效期；有效期已过滤，仅保留未过期记录 */
    private data class RemarkInfo(
        val remark: String,
        val expireAt: LocalDateTime?
    )

    private data class BuiltForecast(
        val scope: VipScope,
        val rows: List<StockoutMsnRow>,
        val cellsByMsn: Map<String, Map<String, StockCell>>,
        /** 货号 → 条码 → 窗口销量 */
        val salesByMsnBarcode: Map<String, Map<String, Long>>,
        /** 条码 → 尺码 */
        val sizeByBarcode: Map<String, String>,
        /** 货号 → 全量条码预警（含正常条码，供明细弹窗使用） */
        val alertsByMsn: Map<String, List<StockoutBarcodeAlert>>,
        val excludedNoSalesCount: Int,
        val statStart: LocalDate?,
        val statEnd: LocalDate?,
        val boxImportedAt: LocalDateTime?,
        val cloudImportedAt: LocalDateTime?
    )

    /** 货号目录、条码归属与货期：仅在导入批次后变化，按版本 + TTL 缓存 */
    private class Dimensions(
        val version: Long,
        val createdAt: Long,
        val msnSet: HashSet<String>,
        val msnLengths: List<Int>,
        val skuByBarcode: Map<String, ProductBarcodeRow>,
        val productByBarcode: Map<String, ProductBarcodeRow>,
        val productNameByMsn: Map<String, String>,
        val leadTimeByOsn: Map<String, Int>,
        val supplierByMsn: Map<String, String>
    )

    /** 货号主数据（图片 / 品类），按货号增量缓存 */
    private class MsnMetaCache(
        val version: Long,
        val createdAt: Long
    ) {
        val byMsn = ConcurrentHashMap<String, MsnSalesRow>()
        val absent: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())
    }

    private data class CachedBuild(
        val version: Long,
        val createdAt: Long,
        val built: BuiltForecast
    )

    /** 一次预估需要读取的原始数据：订单销量 + 箱库存 + 云仓库存 + 窗口区间 */
    private class QueryBundle(
        val statEnd: LocalDate?,
        val statStart: LocalDate?,
        val orderRows: List<JstBarcodeSalesRow>,
        val boxRows: List<BoxStockRow>,
        val cloudRows: List<BarcodeStockRow>,
        val boxImportedAt: LocalDateTime?,
        val cloudImportedAt: LocalDateTime?
    )

    @Volatile
    private var dimensions: Dimensions? = null

    @Volatile
    private var metaCache: MsnMetaCache? = null

    private val builtCache = ConcurrentHashMap<String, CachedBuild>()

    private val buildLocks = ConcurrentHashMap<String, Any>()

    fun warehouseOptions(): List<WarehouseOption> {
        val configured = mapper.selectVipWarehouses()
            .map { it.trim() }
            .filter { it in MAIN_VIP_SET }
            .distinct()
        val names = if (configured.isEmpty()) MAIN_VIP_WAREHOUSES else MAIN_VIP_WAREHOUSES.filter { it in configured }
        // 不再提供「全部（主仓+主仓（线下款））」合并项，默认按主仓单仓查看
        val options = mutableListOf<WarehouseOption>()
        names.forEach { name ->
            options += WarehouseOption(
                code = VIP_PREFIX + name,
                name = name,
                type = "VIP"
            )
        }
        return options
    }

    fun page(
        pageNum: Long,
        pageSize: Long,
        windowDays: Int,
        keyword: String?,
        osn: List<String>?,
        msn: List<String>?,
        category: String?,
        status: String?,
        sortBy: String?,
        sortOrder: String?,
        warehouse: String?,
        remarkKeyword: String? = null,
        supplier: List<String>? = null,
        supplierCode: List<String>? = null,
        salesTier: List<String>? = null,
        clearance: Boolean? = null,
        tags: List<String>? = null,
        arrival: List<String>? = null
    ): StockoutForecastPage {
        val window = validateWindow(windowDays)
        val rules = loadVipRules()
        val scope = parseScope(warehouse, rules)
        val built = built(window, scope, rules, parseArrivalDates(arrival))
        val statusFilter = status?.trim()?.takeIf {
            it == OUT_OF_STOCK || it == LOW_STOCK || it == NORMAL || it == IGNORED
        }
        val ignoredOsns = ignoredOsns()
        val remarkByMsn = remarkMap(built.rows.map { it.msn })
        // 补货属性（可补 / 起订量 / 货期）直接取商品库最新值：在此页改完立即生效，不受预估缓存影响
        val productByOsn = productInfoMap()
        val overrideByOsn = replenishOverrideMap()
        val supplierByMsn = dimensions().supplierByMsn

        val allRows = built.rows
            .map { row ->
                val product = productByOsn[row.osn]
                val override = overrideByOsn[row.osn]
                val leadTimeDays = override?.leadTimeDays
                    ?: product?.leadTimeDays
                    ?: row.leadTimeDays
                val replenishable = override?.replenishable ?: product?.replenishable ?: true
                val moq = product?.replenishMoq ?: 0
                val alerts = applySuggestions(
                    barcodeAlerts(row.msn, built, window, leadTimeDays),
                    leadTimeDays,
                    moq,
                    replenishable
                )
                val remark = remarkByMsn[row.msn]
                row.copy(
                    ignored = row.osn.isNotBlank() && row.osn in ignoredOsns,
                    remark = remark?.remark.orEmpty(),
                    remarkExpireAt = remark?.expireAt,
                    leadTimeDays = leadTimeDays,
                    supplier = product?.supplier?.takeIf { it.isNotBlank() }
                        ?: supplierByMsn[row.msn].orEmpty(),
                    supplierCode = product?.supplierCode.orEmpty(),
                    tags = product?.tags ?: emptyList(),
                    productTags = product?.tags ?: emptyList(),
                    barcodeCount = alerts.size,
                    outOfStockBarcodeCount = alerts.count { it.status == OUT_OF_STOCK },
                    barcodeAlerts = alerts.filter { it.status != NORMAL },
                    status = alertsSeverity(alerts),
                    replenishable = replenishable,
                    replenishMoq = moq,
                    suggestQty = alerts.sumOf { it.suggestQty },
                    suggestDetails = alerts
                        .filter { it.suggestQty > 0 }
                        .map { StockoutSuggestDetail(it.barcode, it.size, it.suggestQty) },
                    productId = product?.productId
                )
            }
        val predicate = rowPredicate(
            keyword, osn, msn, category, remarkKeyword,
            supplier, supplierCode, salesTier, clearance, tags
        )
        // 清仓 / 独占 / 保留 / 分层信息参与筛选，需要在分页前补齐
        val catalogRows = attachCatalogTags(allRows)
        // 三级品类选项取当前分仓的全量货号，不随已选条件收缩，保证多选可持续追加
        val categories = catalogRows.map { it.categoryName }.distinct().sorted()

        val matched = catalogRows.filter(predicate)
        val active = matched.filter { !it.ignored }
        val ignoredRows = matched.filter { it.ignored }

        val summary = StockoutForecastSummary(
            totalCount = active.size,
            outOfStockCount = active.count { it.status == OUT_OF_STOCK },
            lowStockCount = active.count { it.status == LOW_STOCK },
            normalCount = active.count { it.status == NORMAL },
            totalStock = active.sumOf { it.totalStock.toLong() },
            salesQty = active.sumOf { it.salesQty },
            excludedNoSalesCount = built.excludedNoSalesCount,
            ignoredCount = ignoredRows.size
        )

        val filtered = when (statusFilter) {
            IGNORED -> ignoredRows
            null -> active
            else -> active.filter { it.status == statusFilter }
        }
        val comparator = when (sortBy) {
            "totalStock" -> compareBy<StockoutMsnRow> { it.totalStock }
            "salesQty" -> compareBy { it.salesQty }
            "dailySales" -> compareBy { it.dailySales }
            "msn" -> compareBy { it.msn }
            "osn" -> compareBy { it.osn }
            "leadTimeDays" -> compareBy { it.leadTimeDays }
            "replenishMoq" -> compareBy { it.replenishMoq }
            "suggestQty" -> compareBy { it.suggestQty }
            "inTransitQty" -> compareBy { it.inTransitQty }
            else -> compareBy { it.sellableDays }
        }.thenBy { it.totalStock }
        val sorted = if (sortOrder.equals("desc", ignoreCase = true)) {
            filtered.sortedWith(comparator.reversed())
        } else {
            filtered.sortedWith(comparator)
        }

        val current = pageNum.coerceAtLeast(1)
        val size = pageSize.coerceIn(1, 100)
        val from = ((current - 1) * size).coerceAtMost(sorted.size.toLong()).toInt()
        val to = (from.toLong() + size).coerceAtMost(sorted.size.toLong()).toInt()
        return StockoutForecastPage(
            current = current,
            size = size,
            total = filtered.size.toLong(),
            records = sorted.subList(from, to),
            summary = summary,
            categories = categories,
            statStart = built.statStart,
            statEnd = built.statEnd,
            boxImportedAt = built.boxImportedAt,
            cloudImportedAt = built.cloudImportedAt,
            warehouse = scope.code,
            warehouseName = scope.name
        )
    }

    /**
     * 导出断货预估明细（xlsx）。
     *
     * 只导出有警示的货号：已断货 + 即将断货；
     * 可售正常（无警示）与已忽略（未考核）的款式不参与导出。
     * 搜索条件（款号/货号/商品名称/三级品类）与分仓、销量窗口跟列表一致，导出全量命中行，不受分页限制。
     */
    fun export(
        windowDays: Int,
        keyword: String?,
        osn: List<String>?,
        msn: List<String>?,
        category: String?,
        warehouse: String?,
        remarkKeyword: String? = null,
        supplier: List<String>? = null,
        supplierCode: List<String>? = null,
        salesTier: List<String>? = null,
        clearance: Boolean? = null,
        tags: List<String>? = null,
        arrival: List<String>? = null
    ): StockoutForecastExportFile {
        val window = validateWindow(windowDays)
        val rules = loadVipRules()
        val scope = parseScope(warehouse, rules)
        val built = built(window, scope, rules, parseArrivalDates(arrival))
        val ignoredOsns = ignoredOsns()
        val predicate = rowPredicate(
            keyword, osn, msn, category, remarkKeyword,
            supplier, supplierCode, salesTier, clearance, tags
        )
        val productByOsn = productInfoMap()
        val overrideByOsn = replenishOverrideMap()
        val rows = built.rows
            .filter { it.osn.isBlank() || it.osn !in ignoredOsns }
            .map { row ->
                val product = productByOsn[row.osn]
                val override = overrideByOsn[row.osn]
                val leadTimeDays = override?.leadTimeDays ?: product?.leadTimeDays ?: row.leadTimeDays
                val replenishable = override?.replenishable ?: product?.replenishable ?: true
                val alerts = applySuggestions(
                    barcodeAlerts(row.msn, built, window, leadTimeDays),
                    leadTimeDays,
                    product?.replenishMoq ?: 0,
                    replenishable
                )
                row.copy(
                    leadTimeDays = leadTimeDays,
                    supplier = product?.supplier.orEmpty(),
                    supplierCode = product?.supplierCode.orEmpty(),
                    tags = product?.tags ?: emptyList(),
                    productTags = product?.tags ?: emptyList(),
                    barcodeCount = alerts.size,
                    outOfStockBarcodeCount = alerts.count { it.status == OUT_OF_STOCK },
                    barcodeAlerts = alerts.filter { it.status != NORMAL },
                    status = alertsSeverity(alerts),
                    replenishable = replenishable,
                    replenishMoq = product?.replenishMoq ?: 0,
                    suggestQty = alerts.sumOf { it.suggestQty },
                    suggestDetails = alerts
                        .filter { it.suggestQty > 0 }
                        .map { StockoutSuggestDetail(it.barcode, it.size, it.suggestQty) }
                )
            }
            .let { attachCatalogTags(it) }
            .filter(predicate)
            .filter { it.status != NORMAL }
            .sortedWith(compareBy<StockoutMsnRow>({ it.status != OUT_OF_STOCK }, { it.sellableDays }, { it.totalStock }))
        val content = buildWorkbook(window, scope, built, rows)
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmm"))
        val fileName = "断货预估明细_${scope.name}_$stamp.xlsx"
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
        return StockoutForecastExportFile(fileName, content)
    }

    private fun buildWorkbook(
        windowDays: Int,
        scope: VipScope,
        built: BuiltForecast,
        rows: List<StockoutMsnRow>
    ): ByteArray {
        XSSFWorkbook().use { wb ->
            val sheet = wb.createSheet("断货预估明细")
            val dataFormat = wb.createDataFormat()

            val titleFont = wb.createFont().apply {
                bold = true
                fontHeightInPoints = 14
            }
            val headFont = wb.createFont().apply {
                bold = true
                fontHeightInPoints = 10
            }
            val normalFont = wb.createFont().apply { fontHeightInPoints = 10 }

            val titleStyle = wb.createCellStyle().apply {
                setFont(titleFont)
                setVerticalAlignment(VerticalAlignment.CENTER)
            }
            val infoStyle = wb.createCellStyle().apply {
                setFont(normalFont)
                setVerticalAlignment(VerticalAlignment.CENTER)
                setWrapText(true)
            }
            val headStyle = wb.createCellStyle().apply {
                setFont(headFont)
                setFillForegroundColor(IndexedColors.GREY_25_PERCENT.index)
                setFillPattern(FillPatternType.SOLID_FOREGROUND)
                setAlignment(HorizontalAlignment.CENTER)
                setVerticalAlignment(VerticalAlignment.CENTER)
                setWrapText(true)
                setBorderTop(BorderStyle.THIN)
                setBorderBottom(BorderStyle.THIN)
                setBorderLeft(BorderStyle.THIN)
                setBorderRight(BorderStyle.THIN)
            }
            val textStyle = wb.createCellStyle().apply {
                setFont(normalFont)
                setVerticalAlignment(VerticalAlignment.CENTER)
                setWrapText(true)
                setBorderTop(BorderStyle.THIN)
                setBorderBottom(BorderStyle.THIN)
                setBorderLeft(BorderStyle.THIN)
                setBorderRight(BorderStyle.THIN)
            }
            val intStyle = wb.createCellStyle().apply {
                setFont(normalFont)
                setAlignment(HorizontalAlignment.RIGHT)
                setVerticalAlignment(VerticalAlignment.CENTER)
                setDataFormat(dataFormat.getFormat("0"))
                setBorderTop(BorderStyle.THIN)
                setBorderBottom(BorderStyle.THIN)
                setBorderLeft(BorderStyle.THIN)
                setBorderRight(BorderStyle.THIN)
            }
            val decimalStyle = wb.createCellStyle().apply {
                setFont(normalFont)
                setAlignment(HorizontalAlignment.RIGHT)
                setVerticalAlignment(VerticalAlignment.CENTER)
                setDataFormat(dataFormat.getFormat("0.00"))
                setBorderTop(BorderStyle.THIN)
                setBorderBottom(BorderStyle.THIN)
                setBorderLeft(BorderStyle.THIN)
                setBorderRight(BorderStyle.THIN)
            }

            val headers = listOf(
                "货号", "款号", "商品名称", "三级品类", "供应商", "供应商编码", "标签", "分仓",
                "总库存", "主仓", "进货仓", "天猫仓", "云仓", "在途", "条码数", "断货条码数", "条码预警",
                "窗口销量", "日均销量", "可售天数", "货期(天)", "建议补货", "状态", "销量明细"
            )
            val lastCol = headers.size - 1

            sheet.createRow(0).apply {
                heightInPoints = 24f
                createCell(0).apply {
                    setCellValue("断货预估明细（仅含已断货 / 即将断货，可售正常与已忽略款式不导出）")
                    cellStyle = titleStyle
                }
            }
            sheet.addMergedRegion(CellRangeAddress(0, 0, 0, lastCol))

            val range = if (built.statStart != null && built.statEnd != null) {
                "${built.statStart} ~ ${built.statEnd}"
            } else {
                "暂无有效订单"
            }
            val info = buildString {
                append("销量窗口：近 ").append(windowDays).append(" 天")
                append("　分仓：").append(scope.name)
                append("　有效订单区间：").append(range)
                append("　导出时间：").append(LocalDateTime.now().format(EXPORT_TIME_FORMAT))
                append("　共 ").append(rows.size).append(" 个货号")
            }
            sheet.createRow(1).apply {
                heightInPoints = 18f
                createCell(0).apply {
                    setCellValue(info)
                    cellStyle = infoStyle
                }
            }
            sheet.addMergedRegion(CellRangeAddress(1, 1, 0, lastCol))

            val headRow = sheet.createRow(2).apply { heightInPoints = 26f }
            headers.forEachIndexed { index, title ->
                headRow.createCell(index).apply {
                    setCellValue(title)
                    cellStyle = headStyle
                }
            }

            rows.forEachIndexed { offset, row ->
                val excelRow = sheet.createRow(offset + 3).apply { heightInPoints = 30f }
                var col = 0
                fun text(value: String) {
                    excelRow.createCell(col++).apply {
                        setCellValue(value)
                        cellStyle = textStyle
                    }
                }
                fun number(value: Int) {
                    excelRow.createCell(col++).apply {
                        setCellValue(value.toDouble())
                        cellStyle = intStyle
                    }
                }
                fun decimal(value: BigDecimal) {
                    excelRow.createCell(col++).apply {
                        setCellValue(value.toDouble())
                        cellStyle = decimalStyle
                    }
                }
                text(row.msn)
                text(row.osn)
                text(row.productName)
                text(row.categoryName)
                text(row.supplier)
                text(row.supplierCode)
                text(row.tags.joinToString("、"))
                text(row.warehouseName)
                number(row.totalStock)
                number(row.mainStock)
                number(row.purchaseStock)
                number(row.tmallStock)
                number(row.cloudStock)
                number(row.inTransitQty)
                number(row.barcodeCount)
                number(row.outOfStockBarcodeCount)
                text(barcodeAlertText(row))
                number(row.salesQty.toInt())
                decimal(row.dailySales)
                decimal(row.sellableDays)
                number(row.leadTimeDays)
                number(row.suggestQty)
                text(statusLabel(row.status))
                text(
                    row.platformSales.joinToString("\n") { sale ->
                        val shop = sale.shopName.ifBlank { sale.platform }
                        val suffix = if (sale.shopName.isBlank()) "" else "（${sale.platform}）"
                        "$shop$suffix ${sale.quantity}"
                    }
                )
            }

            val widths = intArrayOf(
                16, 14, 46, 18, 18, 14, 28, 16,
                10, 10, 10, 10, 10, 9, 9, 11, 34,
                10, 10, 10, 10, 10, 11, 46
            )
            widths.forEachIndexed { index, width -> sheet.setColumnWidth(index, width * 256) }
            if (rows.isNotEmpty()) {
                sheet.setAutoFilter(CellRangeAddress(2, rows.size + 2, 0, lastCol))
            }
            sheet.createFreezePane(0, 3)

            val out = ByteArrayOutputStream()
            wb.write(out)
            return out.toByteArray()
        }
    }

    private fun statusLabel(status: String): String = when (status) {
        OUT_OF_STOCK -> "已断货"
        LOW_STOCK -> "即将断货"
        else -> "可售正常"
    }

    /** 批量忽略/取消忽略款式（按款号 osn） */
    @Transactional
    fun setIgnored(osns: List<String>, ignored: Boolean): Int {
        val targets = osns.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (targets.isEmpty()) return 0
        if (ignored) {
            jdbcTemplate.batchUpdate(
                "INSERT IGNORE INTO inventory_stockout_ignore (osn, create_time) VALUES (?, NOW())",
                targets.map { arrayOf<Any>(it) }
            )
        } else {
            val placeholders = targets.joinToString(",") { "?" }
            jdbcTemplate.update(
                "DELETE FROM inventory_stockout_ignore WHERE osn IN ($placeholders)",
                *targets.toTypedArray()
            )
        }
        return targets.size
    }

    private fun ignoredOsns(): Set<String> =
        jdbcTemplate.queryForList("SELECT osn FROM inventory_stockout_ignore", String::class.java)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

    /** 货号 → 备注，一次性载入当前列表涉及的货号，已过期的备注不返回（自动过期） */
    private fun remarkMap(msns: List<String>): Map<String, RemarkInfo> {
        val targets = msns.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (targets.isEmpty()) return emptyMap()
        val result = HashMap<String, RemarkInfo>(targets.size)
        targets.chunked(500).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            jdbcTemplate.query(
                "SELECT msn, remark, expire_time FROM inventory_stockout_remark " +
                    "WHERE msn IN ($placeholders) " +
                    "AND (expire_time IS NULL OR expire_time > NOW())",
                { rs, _ ->
                    val expireAt = rs.getTimestamp("expire_time")?.toLocalDateTime()
                    Triple(rs.getString("msn"), rs.getString("remark").orEmpty(), expireAt)
                },
                *chunk.toTypedArray()
            ).forEach { (msn, remark, expireAt) ->
                if (remark.isNotBlank()) result[msn.trim()] = RemarkInfo(remark, expireAt)
            }
        }
        return result
    }

    /**
     * 保存货号备注；备注传空即删除该货号备注，同时清除有效期。
     * expireAt 传 yyyy-MM-dd，缺省按 15 天后过期；到期后备注不再展示。
     * 返回 1 表示已保存/更新，0 表示已清空。
     */
    fun setRemark(msn: String, remark: String, expireAt: String? = null): Int {
        val target = msn.trim()
        if (target.isEmpty()) throw IllegalArgumentException("货号不能为空")
        val text = remark.trim()
        if (text.isEmpty()) {
            jdbcTemplate.update("DELETE FROM inventory_stockout_remark WHERE msn = ?", target)
            return 0
        }
        if (text.length > 500) throw IllegalArgumentException("备注最多 500 字")
        val expireTime = parseRemarkExpire(expireAt)
        jdbcTemplate.update(
            "INSERT INTO inventory_stockout_remark (msn, remark, expire_time) VALUES (?, ?, ?) " +
                "ON DUPLICATE KEY UPDATE remark = VALUES(remark), expire_time = VALUES(expire_time), " +
                "update_time = NOW()",
            target,
            text,
            expireTime
        )
        return 1
    }

    /** 备注有效期：按天结束时间（23:59:59），缺省 15 天 */
    private fun parseRemarkExpire(expireAt: String?): LocalDateTime {
        val date = expireAt?.trim()?.takeIf { it.isNotEmpty() }
            ?.let {
                runCatching { LocalDate.parse(it) }
                    .getOrElse { throw IllegalArgumentException("备注有效期格式应为 yyyy-MM-dd") }
            }
            ?: LocalDate.now().plusDays(15)
        if (date < LocalDate.now()) throw IllegalArgumentException("备注有效期不能早于今天")
        return date.atTime(23, 59, 59)
    }

    /** 款号 → 商品库资料（补货属性 / 供应商 / 商品标签），货期改了立即重算断货状态 */
    private fun productInfoMap(): Map<String, ProductReplenishInfo> =
        jdbcTemplate.query(
            "SELECT id, osn, replenishable, replenish_moq, lead_time_days, supplier, supplier_code, tags " +
                "FROM product WHERE osn IS NOT NULL AND osn <> ''"
        ) { rs, _ ->
            val osn = rs.getString("osn").trim()
            osn to ProductReplenishInfo(
                productId = rs.getLong("id"),
                replenishable = rs.getBoolean("replenishable"),
                replenishMoq = rs.getInt("replenish_moq"),
                leadTimeDays = rs.getInt("lead_time_days"),
                supplier = rs.getString("supplier").orEmpty(),
                supplierCode = rs.getString("supplier_code").orEmpty(),
                tags = parseProductTags(rs.getString("tags"))
            )
        }.toMap()

    /** product.tags 存 JSON 数组，异常内容按逗号兜底 */
    private fun parseProductTags(raw: String?): List<String> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text == "[]") return emptyList()
        val quoted = Regex("\"([^\"]*)\"").findAll(text)
            .map { it.groupValues[1].trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (quoted.isNotEmpty()) return quoted
        return text.trim('[', ']').split(",")
            .map { it.trim().trim('"') }
            .filter { it.isNotEmpty() }
    }

    /**
     * 条码维度预警：库存与销量都按条码自身计算。
     * 库存为 0 即已断货；有销量且可售天数不超过货期即即将断货。
     * 条码集合取「库存条码 ∪ 订单条码」，卖出但无库存的条码也会判为已断货。
     */
    private fun computeBarcodeAlerts(
        msn: String,
        cellsByMsn: Map<String, Map<String, StockCell>>,
        salesByMsnBarcode: Map<String, Map<String, Long>>,
        sizeByBarcode: Map<String, String>,
        windowDays: Int,
        leadTimeDays: Int
    ): List<StockoutBarcodeAlert> {
        val cells = cellsByMsn[msn].orEmpty()
        val sales = salesByMsnBarcode[msn].orEmpty()
        if (cells.isEmpty() && sales.isEmpty()) return emptyList()
        val barcodes = LinkedHashSet<String>(cells.size + sales.size)
        barcodes.addAll(cells.keys)
        barcodes.addAll(sales.keys)
        val window = windowDays.toBigDecimal()
        val lead = leadTimeDays.toBigDecimal()
        return barcodes.map { barcode ->
            val cell = cells[barcode]
            val stock = cell?.total ?: 0
            val inTransit = cell?.inTransitQty ?: 0
            // 断货判断与可售天数按「物理库存 + 在途」计算，展示的库存仍为物理库存
            val available = stock + inTransit
            val qty = sales[barcode] ?: 0L
            val daily = qty.toBigDecimal().divide(window, 3, RoundingMode.HALF_UP)
            val sellable = if (daily > BigDecimal.ZERO) {
                available.toBigDecimal().divide(daily, 2, RoundingMode.HALF_UP)
            } else {
                BigDecimal.ZERO
            }
            val status = when {
                available <= 0 -> OUT_OF_STOCK
                qty > 0 && sellable <= lead -> LOW_STOCK
                else -> NORMAL
            }
            StockoutBarcodeAlert(
                barcode = barcode,
                size = sizeByBarcode[barcode].orEmpty(),
                totalStock = stock,
                inTransitQty = inTransit,
                salesQty = qty,
                dailySales = daily,
                sellableDays = sellable,
                status = status
            )
        }.sortedWith(
            compareBy<StockoutBarcodeAlert>(
                { when (it.status) { OUT_OF_STOCK -> 0; LOW_STOCK -> 1; else -> 2 } },
                { it.size.ifBlank { it.barcode } }
            )
        )
    }

    private fun barcodeAlerts(
        msn: String,
        built: BuiltForecast,
        windowDays: Int,
        leadTimeDays: Int
    ): List<StockoutBarcodeAlert> = computeBarcodeAlerts(
        msn,
        built.cellsByMsn,
        built.salesByMsnBarcode,
        built.sizeByBarcode,
        windowDays,
        leadTimeDays
    )

    /**
     * 建议补货数量：先按条码「货期日均需求 − 当前库存」得到可售差值，
     * 款合计低于起订量时抬升到起订量，抬升部分按条码窗口销量占比分摊（最大余数法取整）。
     * 款不可补时建议补货全部为 0。
     */
    private fun applySuggestions(
        alerts: List<StockoutBarcodeAlert>,
        leadTimeDays: Int,
        moq: Int,
        replenishable: Boolean
    ): List<StockoutBarcodeAlert> {
        if (alerts.isEmpty()) return alerts
        if (!replenishable) return alerts.map { it.copy(suggestQty = 0) }
        val lead = leadTimeDays.coerceAtLeast(0).toBigDecimal()
        val gaps = alerts.map { alert ->
            val need = alert.dailySales.multiply(lead).setScale(0, RoundingMode.CEILING).toInt()
            (need - alert.totalStock - alert.inTransitQty).coerceAtLeast(0)
        }
        val rawTotal = gaps.sum()
        if (rawTotal <= 0) return alerts.map { it.copy(suggestQty = 0) }
        val targetTotal = if (moq > 0) maxOf(rawTotal, moq) else rawTotal
        val extraByBarcode = if (targetTotal > rawTotal) {
            distributeExtra(alerts, gaps, targetTotal - rawTotal)
        } else {
            IntArray(alerts.size)
        }
        return alerts.mapIndexed { index, alert ->
            alert.copy(suggestQty = gaps[index] + extraByBarcode[index])
        }
    }

    /** 起订量抬升部分按条码销量占比分摊；全部无销量时按缺口占比，再退化为均分 */
    private fun distributeExtra(
        alerts: List<StockoutBarcodeAlert>,
        gaps: List<Int>,
        extra: Int
    ): IntArray {
        val salesWeights = alerts.map { it.salesQty.toDouble() }
        val weights = when {
            salesWeights.sum() > 0.0 -> salesWeights
            gaps.sum() > 0 -> gaps.map { it.toDouble() }
            else -> List(alerts.size) { 1.0 }
        }
        val totalWeight = weights.sum()
        val exact = weights.map { it / totalWeight * extra }
        val result = exact.map { it.toInt() }.toMutableList()
        var remain = extra - result.sum()
        if (remain > 0) {
            val order = exact.indices.sortedByDescending { exact[it] - result[it] }
            var cursor = 0
            while (remain > 0) {
                result[order[cursor % order.size]] += 1
                cursor += 1
                remain -= 1
            }
        }
        return result.toIntArray()
    }

    /** 行状态取条码中最严重的一个 */
    private fun alertsSeverity(alerts: List<StockoutBarcodeAlert>): String = when {
        alerts.any { it.status == OUT_OF_STOCK } -> OUT_OF_STOCK
        alerts.any { it.status == LOW_STOCK } -> LOW_STOCK
        else -> NORMAL
    }

    /** 「S码、M码已断货；L码即将断货」：按尺码归组，尺码缺失时回退条码 */
    private fun barcodeAlertText(row: StockoutMsnRow): String {
        fun labelOf(alert: StockoutBarcodeAlert): String {
            if (alert.size.isBlank()) return "条码 ${alert.barcode}"
            val size = alert.size.removeSuffix("码")
            return "${size}码"
        }
        fun labels(status: String) = row.barcodeAlerts
            .filter { it.status == status }
            .map(::labelOf)
            .distinct()
            .joinToString("、")
        val parts = mutableListOf<String>()
        val out = labels(OUT_OF_STOCK)
        if (out.isNotEmpty()) parts += "${out}已断货"
        val low = labels(LOW_STOCK)
        if (low.isNotEmpty()) parts += "${low}即将断货"
        return parts.joinToString("；")
    }

    /** 商品列表同款标签：清仓 → 独占 → 保留 → 销售分层 → 附加分层 → 商品标签 */
    private fun attachCatalogTags(rows: List<StockoutMsnRow>): List<StockoutMsnRow> {
        if (rows.isEmpty()) return rows
        val osns = rows.map { it.osn }.filter { it.isNotBlank() }.distinct()
        if (osns.isEmpty()) return rows
        val tiers = productSalesTierService.mapByOsns(osns)
        val locks = productLockService.mapByOsns(osns)
        val clearances = productClearanceService.startedPlanNames(osns)
        return rows.map { row ->
            val tier = tiers[row.osn]
            val clearance = clearances[row.osn]?.takeIf { it.isNotBlank() }
            val lock = locks[row.osn]
            val tags = mutableListOf<String>()
            clearance?.let { tags += "清仓款+$it" }
            lock?.exclusive?.let { tags += "独占·${it.platform}" }
            lock?.reserved?.forEach { tags += "保留·${it.platform}" }
            if (tier != null) {
                if (tier.tier > 0 && tier.tierName.isNotBlank()) tags += tier.tierName
                tags += tier.tags
            }
            row.copy(
                tags = (tags + row.tags).distinct(),
                salesTier = tier?.tier ?: 0,
                salesTierName = tier?.tierName.orEmpty(),
                salesTierTags = tier?.tags ?: emptyList(),
                clearancePlanName = clearance,
                exclusivePlatform = lock?.exclusive?.platform,
                reservedPlatforms = lock?.reserved?.map { it.platform } ?: emptyList()
            )
        }
    }

    /** 款号 → 断货预估页的人工补货覆盖（商品库没有的款走这张表） */
    private fun replenishOverrideMap(): Map<String, ReplenishOverride> =
        jdbcTemplate.query(
            "SELECT osn, replenishable, lead_time_days FROM inventory_stockout_replenish"
        ) { rs, _ ->
            val osn = rs.getString("osn").trim()
            val flag = rs.getObject("replenishable")
            val lead = rs.getObject("lead_time_days")
            osn to ReplenishOverride(
                replenishable = if (flag == null) null else rs.getBoolean("replenishable"),
                leadTimeDays = if (lead == null) null else rs.getInt("lead_time_days")
            )
        }.toMap()

    /**
     * 修改款维度补货属性（断货预估页直接维护货期 / 可补），仅更新传入字段。
     * 商品库存在的款直接写商品表（商品列表同步可见），不存在的款落到断货预估覆盖表。
     */
    fun updateReplenish(osn: String, leadTimeDays: Int?, replenishable: Boolean?): Int {
        val target = osn.trim()
        if (target.isEmpty()) throw IllegalArgumentException("款号不能为空")
        if (leadTimeDays == null && replenishable == null) {
            throw IllegalArgumentException("没有需要修改的补货属性")
        }
        leadTimeDays?.let {
            if (it < 0 || it > 365) throw IllegalArgumentException("货期需在 0-365 天之间")
        }
        val inProduct = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM product WHERE osn = ?", Int::class.java, target
        ) ?: 0
        if (inProduct > 0) {
            val sets = mutableListOf<String>()
            val args = mutableListOf<Any>()
            leadTimeDays?.let { sets += "lead_time_days = ?"; args += it }
            replenishable?.let { sets += "replenishable = ?"; args += if (it) 1 else 0 }
            args += target
            return jdbcTemplate.update(
                "UPDATE product SET ${sets.joinToString(", ")} WHERE osn = ?",
                *args.toTypedArray()
            )
        }
        jdbcTemplate.update(
            "INSERT INTO inventory_stockout_replenish (osn, replenishable, lead_time_days) VALUES (?, ?, ?) " +
                "ON DUPLICATE KEY UPDATE " +
                "replenishable = COALESCE(VALUES(replenishable), replenishable), " +
                "lead_time_days = COALESCE(VALUES(lead_time_days), lead_time_days), " +
                "update_time = NOW()",
            target,
            replenishable?.let { if (it) 1 else 0 },
            leadTimeDays
        )
        return 1
    }

    fun barcodes(
        msn: String,        windowDays: Int,
        warehouse: String?,
        arrival: List<String>? = null
    ): StockoutBarcodeView {
        val window = validateWindow(windowDays)
        val rules = loadVipRules()
        val built = built(window, parseScope(ALL, rules), rules, parseArrivalDates(arrival))
        val target = msn.trim()
        if (target.isEmpty()) throw IllegalArgumentException("货号不能为空")
        val row = built.rows.firstOrNull { it.msn == target }
            ?: throw IllegalArgumentException("货号 $target 在近 ${window} 天内无有效订单，不参与预估")
        val cells = built.cellsByMsn[target] ?: emptyMap()
        // 与列表口径一致：货期 / 可补 / 起订量取商品库最新值，商品库没有的款走人工覆盖
        val product = productInfoMap()[row.osn]
        val override = replenishOverrideMap()[row.osn]
        val leadTimeDays = override?.leadTimeDays ?: product?.leadTimeDays ?: row.leadTimeDays
        val replenishable = override?.replenishable ?: product?.replenishable ?: true
        val moq = product?.replenishMoq ?: 0
        val alerts = applySuggestions(
            barcodeAlerts(target, built, window, leadTimeDays),
            leadTimeDays,
            moq,
            replenishable
        )
        val barcodes = alerts
            .sortedWith(compareBy({ it.totalStock }, { it.barcode }))
            .map { alert ->
                val cell = cells[alert.barcode]
                StockoutBarcodeRow(
                    barcode = alert.barcode,
                    size = alert.size,
                    mainStock = cell?.mainStock ?: 0,
                    purchaseStock = cell?.purchaseStock ?: 0,
                    tmallStock = cell?.tmallStock ?: 0,
                    boxStock = cell?.boxStock ?: 0,
                    cloudStock = cell?.cloudStock ?: 0,
                    totalStock = alert.totalStock,
                    inTransitQty = alert.inTransitQty,
                    salesQty = alert.salesQty,
                    dailySales = alert.dailySales,
                    sellableDays = alert.sellableDays,
                    status = alert.status,
                    suggestQty = alert.suggestQty
                )
            }
        return StockoutBarcodeView(
            msn = row.msn,
            osn = row.osn,
            totalStock = row.totalStock,
            inTransitQty = alerts.sumOf { it.inTransitQty },
            dailySales = row.dailySales,
            sellableDays = row.sellableDays,
            msnStatus = alertsSeverity(alerts),
            suggestQty = alerts.sumOf { it.suggestQty },
            replenishable = replenishable,
            replenishMoq = moq,
            barcodes = barcodes
        )
    }

    /** 首页库存看板：仅统计唯品会前缀分仓为主仓/主仓（线下款）的款式 */
    fun dashboard(): StockoutDashboard {
        val rules = loadVipRules()
        val built = built(7, parseScope(ALL, rules), rules, emptyList())
        val cells = built.cellsByMsn.values.flatMap { it.values }
        val mainStock = cells.sumOf { it.mainStock }.toLong()
        val purchaseStock = cells.sumOf { it.purchaseStock }.toLong()
        val tmallStock = cells.sumOf { it.tmallStock }.toLong()
        val cloudStock = cells.sumOf { it.cloudStock }.toLong()
        val vipStock = LinkedHashMap<String, Long>()
        built.cellsByMsn.forEach { (msn, msnCells) ->
            val warehouse = vipWarehouse(msn, rules)
            vipStock[warehouse] = (vipStock[warehouse] ?: 0L) + msnCells.values.sumOf { it.total }
        }
        val vipBranches = MAIN_VIP_WAREHOUSES.mapNotNull { name ->
            vipStock[name]?.let { BranchStockRow(name, it) }
        }
        val rows = built.rows
        // 供应商维度：按商品资料供应商汇总参与预估货号的库存
        val supplierByMsn = dimensions().supplierByMsn
        val supplierAgg = HashMap<String, LongArray>()
        rows.forEach { row ->
            val name = supplierByMsn[row.msn] ?: UNKNOWN_SUPPLIER
            val agg = supplierAgg.getOrPut(name) { LongArray(2) }
            agg[0] += row.totalStock
            agg[1] += 1
        }
        val supplierStocks = supplierAgg.entries
            .sortedByDescending { it.value[0] }
            .map { SupplierStockRow(it.key, it.value[0], it.value[1].toInt()) }
        val topRisk = rows
            .filter { it.status == OUT_OF_STOCK || it.status == LOW_STOCK }
            .sortedWith(compareBy({ it.sellableDays }, { it.totalStock }))
            .take(8)
        return StockoutDashboard(
            totalStock = mainStock + purchaseStock + tmallStock + cloudStock,
            mainStock = mainStock,
            purchaseStock = purchaseStock,
            tmallStock = tmallStock,
            cloudStock = cloudStock,
            totalMsnCount = rows.size,
            outOfStockCount = rows.count { it.status == OUT_OF_STOCK },
            lowStockCount = rows.count { it.status == LOW_STOCK },
            normalCount = rows.count { it.status == NORMAL },
            excludedNoSalesCount = built.excludedNoSalesCount,
            statStart = built.statStart,
            statEnd = built.statEnd,
            boxImportedAt = built.boxImportedAt,
            cloudImportedAt = built.cloudImportedAt,
            composition = listOf(
                BranchStockRow("主仓", mainStock),
                BranchStockRow("进货仓", purchaseStock),
                BranchStockRow("天猫仓", tmallStock),
                BranchStockRow("云仓", cloudStock)
            ),
            vipBranches = vipBranches,
            supplierStocks = supplierStocks,
            cloudBranches = emptyList(),
            topRisk = topRisk
        )
    }

    /** 首页看板「未设置供应商」货号明细：口径与供应商库存卡片一致（近 7 天、主仓/主仓（线下款）） */
    fun dashboardUnsetSupplierRows(): List<StockoutMsnRow> {
        val rules = loadVipRules()
        val built = built(7, parseScope(ALL, rules), rules, emptyList())
        val supplierByMsn = dimensions().supplierByMsn
        return built.rows
            .filter { supplierByMsn[it.msn].isNullOrBlank() }
            .sortedByDescending { it.totalStock }
    }

    /** 回货时间筛选项：来自金山文档导入的补货在途，按回货日期汇总 */
    fun inTransitArrivals(): List<InTransitArrivalOption> = jdbcTemplate.query(
        "SELECT expected_date, SUM(qty) AS qty, COUNT(*) AS cnt FROM inventory_in_transit " +
            "WHERE expected_date IS NOT NULL GROUP BY expected_date ORDER BY expected_date"
    ) { rs, _ ->
        InTransitArrivalOption(
            date = rs.getDate("expected_date").toLocalDate().toString(),
            qty = rs.getLong("qty"),
            barcodeCount = rs.getInt("cnt")
        )
    }

    /** 补货在途明细（人工维护列表）：按条码模糊 / 回货日期 / 货号过滤，最多 1000 行 */
    fun inTransitRows(keyword: String?, arrival: List<String>?, msn: String? = null): List<InTransitRow> {
        val sql = StringBuilder(
            "SELECT barcode, expected_date, qty, imported_by, imported_at FROM inventory_in_transit"
        )
        val conditions = mutableListOf<String>()
        val args = mutableListOf<Any>()
        msn?.trim()?.takeIf { it.isNotEmpty() }?.let {
            // inventory_in_transit 与 product_sku 的 barcode 排序规则可能不同，两侧显式指定避免 Illegal mix of collations
            conditions += "barcode COLLATE utf8mb4_general_ci IN " +
                "(SELECT barcode COLLATE utf8mb4_general_ci FROM product_sku WHERE msn = ?)"
            args += it
        }
        keyword?.trim()?.takeIf { it.isNotEmpty() }?.let {
            conditions += "barcode LIKE ?"
            args += "%$it%"
        }
        val dates = parseArrivalDates(arrival)
        if (dates.isNotEmpty()) {
            conditions += "expected_date IN (${dates.joinToString(",") { "?" }})"
            dates.forEach { args += java.sql.Date.valueOf(it) }
        }
        if (conditions.isNotEmpty()) sql.append(" WHERE ").append(conditions.joinToString(" AND "))
        sql.append(" ORDER BY expected_date, barcode LIMIT 1000")
        return jdbcTemplate.query(sql.toString(), { rs, _ ->
            InTransitRow(
                barcode = rs.getString("barcode"),
                expectedDate = rs.getDate("expected_date").toLocalDate().toString(),
                qty = rs.getInt("qty"),
                importedBy = rs.getString("imported_by"),
                importedAt = rs.getTimestamp("imported_at")?.toLocalDateTime()
            )
        }, *args.toTypedArray())
    }

    /** 人工维护补货在途：qty<=0 删除该条码当日记录，否则覆盖数量 */
    @Transactional
    fun saveInTransitRow(request: InTransitSaveRequest, username: String): Boolean {
        val barcode = request.barcode.trim()
        if (barcode.isEmpty()) throw IllegalArgumentException("条码不能为空")
        if (barcode.length > 64) throw IllegalArgumentException("条码长度不能超过 64 位")
        val date = runCatching { LocalDate.parse(request.expectedDate.trim()) }
            .getOrElse { throw IllegalArgumentException("回货日期格式应为 yyyy-MM-dd") }
        if (request.qty < 0) throw IllegalArgumentException("在途数量不能小于 0")
        val day = java.sql.Date.valueOf(date)
        if (request.qty == 0) {
            jdbcTemplate.update(
                "DELETE FROM inventory_in_transit WHERE barcode = ? AND expected_date = ?",
                barcode, day
            )
        } else {
            jdbcTemplate.update(
                "INSERT INTO inventory_in_transit (barcode, expected_date, qty, doc_token, imported_by, imported_at) " +
                    "VALUES (?, ?, ?, '', ?, NOW()) " +
                    "ON DUPLICATE KEY UPDATE qty = VALUES(qty), imported_by = VALUES(imported_by), imported_at = NOW()",
                barcode, day, request.qty, username
            )
        }
        cache.invalidate()
        return true
    }

    /** 首屏预热：启动后异步算一次默认窗口（近 7 天 / 全部分仓），用户进页面即命中缓存 */
    @EventListener(ApplicationReadyEvent::class)
    fun warmUp() {
        Thread {
            runCatching { Thread.sleep(3_000) }
            runCatching {
                val rules = loadVipRules()
                built(7, parseScope(ALL, rules), rules, emptyList())
                log.info("断货预估缓存预热完成")
            }.onFailure { log.warn("断货预估缓存预热失败：{}", it.message) }
        }.apply {
            name = "stockout-forecast-warmup"
            isDaemon = true
        }.start()
    }

    /**
     * 取预估结果：命中缓存直接返回，未命中时按 key 加锁重算，避免并发重复计算。
     */
    private fun built(
        windowDays: Int,
        scope: VipScope,
        rules: List<VipRule>,
        arrivalDates: List<LocalDate>
    ): BuiltForecast {
        val version = cache.version()
        val arrivalKey = arrivalDates.joinToString(",") { it.toString() }
        val key = "$windowDays|${scope.code}|$arrivalKey"
        builtCache[key]?.takeIf { it.version == version && it.createdAt + BUILT_TTL_MS > System.currentTimeMillis() }
            ?.let { return it.built }

        val lock = buildLocks.computeIfAbsent(key) { Any() }
        synchronized(lock) {
            builtCache[key]
                ?.takeIf { it.version == version && it.createdAt + BUILT_TTL_MS > System.currentTimeMillis() }
                ?.let { return it.built }
            val built = build(windowDays, scope, rules, arrivalDates)
            builtCache[key] = CachedBuild(version, System.currentTimeMillis(), built)
            return built
        }
    }

    private fun build(
        windowDays: Int,
        scope: VipScope,
        rules: List<VipRule>,
        arrivalDates: List<LocalDate>
    ): BuiltForecast {
        val started = System.currentTimeMillis()
        val dims = dimensions()
        val dimsCost = System.currentTimeMillis() - started

        val queryStarted = System.currentTimeMillis()
        // 订单销量、箱库存、云仓库存互不依赖，并行读取，冷启动时省掉串行等待
        val bundle: QueryBundle = runBlocking {
            val salesTask = async(Dispatchers.IO) {
                val end = mapper.selectMaxOrderTime()?.toLocalDate()
                val start = end?.minusDays(windowDays - 1L)
                val rows = if (start != null) {
                    mapper.selectOrderSalesByBarcode(start.atStartOfDay(), end.plusDays(1).atStartOfDay())
                } else {
                    emptyList()
                }
                Triple(end, start, rows)
            }
            val boxTask = async(Dispatchers.IO) { mapper.selectBoxStockByBarcodeBoth() }
            val cloudTask = async(Dispatchers.IO) { mapper.selectCloudStockByBarcode() }
            // 导入时间只用于展示，跟着预估结果一起缓存，避免每次翻页都全表扫 MAX(imported_at)
            val stampTask = async(Dispatchers.IO) {
                mapper.selectBoxImportedAt() to mapper.selectCloudImportedAt()
            }
            val sales = salesTask.await()
            val stamps = stampTask.await()
            QueryBundle(
                statEnd = sales.first,
                statStart = sales.second,
                orderRows = sales.third,
                boxRows = boxTask.await(),
                cloudRows = cloudTask.await(),
                boxImportedAt = stamps.first,
                cloudImportedAt = stamps.second
            )
        }
        val queryCost = System.currentTimeMillis() - queryStarted

        val calcStarted = System.currentTimeMillis()
        val msnSet = dims.msnSet
        val msnLengths = dims.msnLengths
        val skuByBarcode = dims.skuByBarcode
        val productByBarcode = dims.productByBarcode

        val osnSet = HashSet<String>(512)
        skuByBarcode.values.forEach { if (it.osn.isNotBlank()) osnSet += it.osn }
        productByBarcode.values.forEach { if (it.osn.isNotBlank()) osnSet += it.osn }
        bundle.orderRows.forEach { if (it.osn.isNotBlank()) osnSet += it.osn }
        val osnLengths = osnSet.asSequence()
            .filter { it.length >= 6 }
            .map { it.length }
            .distinct()
            .sortedDescending()
            .toList()

        val salesByMsn = LinkedHashMap<String, SalesAgg>()
        // 条码自身销量：断货判断按条码，可售天数与预警文案都以此为准
        val salesByMsnBarcode = HashMap<String, MutableMap<String, Long>>()
        bundle.orderRows.forEach { row ->
            val key = resolveSalesMsn(row.barcode, row.osn, msnSet, msnLengths, skuByBarcode, productByBarcode)
                ?: return@forEach
            if (!isVipMainStyle(key, scope, rules)) return@forEach
            val agg = salesByMsn.getOrPut(key) { SalesAgg() }
            if (agg.osn.isBlank() && row.osn.isNotBlank()) agg.osn = row.osn
            if (agg.productName.isBlank() && row.productName.isNotBlank()) agg.productName = row.productName
            agg.salesQty += row.salesQty
            val platform = row.platform.ifBlank { "其他平台" }
            val shopKey = PlatformShop(platform, shopLabel(platform, row.shopName))
            agg.byPlatform[shopKey] = (agg.byPlatform[shopKey] ?: 0L) + row.salesQty
            val byBarcode = salesByMsnBarcode.getOrPut(key) { HashMap() }
            byBarcode[row.barcode] = (byBarcode[row.barcode] ?: 0L) + row.salesQty
        }
        val sizeByBarcode = HashMap<String, String>(skuByBarcode.size)
        skuByBarcode.forEach { (barcode, info) ->
            if (info.size.isNotBlank()) sizeByBarcode[barcode] = info.size
        }

        // 库存始终按物理仓口径汇总：主仓 + 进货仓 + 天猫仓 + 云仓全国
        val stockByBarcode = HashMap<String, StockCell>(bundle.boxRows.size + bundle.cloudRows.size)
        bundle.boxRows.forEach { row ->
            val cell = stockByBarcode.getOrPut(row.barcode) { StockCell() }
            cell.mainStock += row.mainStock
            cell.purchaseStock += row.purchaseStock
            cell.tmallStock += row.tmallStock
        }
        bundle.cloudRows.forEach { row ->
            stockByBarcode.getOrPut(row.barcode) { StockCell() }.cloudStock += row.stock
        }

        // 只保留可能属于当前分仓的条码再逐条归属：非唯品会主仓前缀的条码直接跳过，
        // 避免几十万条码逐条做「最长货号前缀 + 款号前缀」匹配
        val mainPrefixes = rules
            .filter { it.warehouseName in MAIN_VIP_SET && (scope.warehouseName == null || it.warehouseName == scope.warehouseName) }
            .map { it.prefix }
        val cellsByMsn = HashMap<String, MutableMap<String, StockCell>>()
        stockByBarcode.forEach { (barcode, cell) ->
            val mappedMsn = skuByBarcode[barcode]?.msn ?: productByBarcode[barcode]?.msn
            val maybeMain = startsWithAny(barcode, mainPrefixes) ||
                (mappedMsn != null && startsWithAny(mappedMsn, mainPrefixes))
            if (!maybeMain) return@forEach
            val key = resolveStockMsn(barcode, msnSet, msnLengths, skuByBarcode, productByBarcode)
                ?: resolveAgainst(barcode, osnSet, osnLengths)
                ?: return@forEach
            if (!isVipMainStyle(key, scope, rules)) return@forEach
            cellsByMsn.getOrPut(key) { LinkedHashMap() }[barcode] = cell
        }

        // 补货在途：按条码归属到货号与分仓，与库存同口径；无库存的条码也要建单元格
        inTransitTotals(arrivalDates).forEach { (barcode, qty) ->
            val mappedMsn = skuByBarcode[barcode]?.msn ?: productByBarcode[barcode]?.msn
            val maybeMain = startsWithAny(barcode, mainPrefixes) ||
                (mappedMsn != null && startsWithAny(mappedMsn, mainPrefixes))
            if (!maybeMain) return@forEach
            val key = resolveStockMsn(barcode, msnSet, msnLengths, skuByBarcode, productByBarcode)
                ?: resolveAgainst(barcode, osnSet, osnLengths)
                ?: return@forEach
            if (!isVipMainStyle(key, scope, rules)) return@forEach
            val cell = cellsByMsn.getOrPut(key) { LinkedHashMap() }
                .getOrPut(barcode) { StockCell() }
            cell.inTransitQty += qty
        }

        val metaByMsn = metaFor(salesByMsn.keys)

        val leadTimeByOsn = dims.leadTimeByOsn
        val alertsByMsn = HashMap<String, List<StockoutBarcodeAlert>>(salesByMsn.size)
        val rows = salesByMsn.mapNotNull { (msn, agg) ->
            val cells = cellsByMsn[msn] ?: emptyMap()
            val mainStock = cells.values.sumOf { it.mainStock }
            val purchaseStock = cells.values.sumOf { it.purchaseStock }
            val tmallStock = cells.values.sumOf { it.tmallStock }
            val boxStock = mainStock + purchaseStock + tmallStock
            val cloudStock = cells.values.sumOf { it.cloudStock }
            val totalStock = boxStock + cloudStock
            val inTransitQty = cells.values.sumOf { it.inTransitQty }
            val dailySales = agg.salesQty.toBigDecimal()
                .divide(windowDays.toBigDecimal(), 3, RoundingMode.HALF_UP)
            val sellableDays = totalStock.toBigDecimal()
                .divide(dailySales, 2, RoundingMode.HALF_UP)
            val meta = metaByMsn[msn]
            val osn = meta?.osn?.takeIf { it.isNotBlank() } ?: agg.osn
            val leadTimeDays = leadTimeByOsn[osn] ?: DEFAULT_LEAD_TIME_DAYS
            val alerts = computeBarcodeAlerts(
                msn, cellsByMsn, salesByMsnBarcode, sizeByBarcode, windowDays, leadTimeDays
            )
            alertsByMsn[msn] = alerts
            // 货号展示可售天数取最严重条码：存在断货条码记为 0，否则取有销量条码中的最小值
            val barcodeSellableDays = when {
                alerts.any { it.status == OUT_OF_STOCK } -> BigDecimal.ZERO
                else -> alerts.filter { it.salesQty > 0 }.minOfOrNull { it.sellableDays }
            }
            val vipWarehouse = vipWarehouse(msn, rules)
            StockoutMsnRow(
                msn = msn,
                osn = osn,
                productName = meta?.productName?.takeIf { it.isNotBlank() }
                    ?: agg.productName.takeIf { it.isNotBlank() }
                    ?: dims.productNameByMsn[msn].orEmpty(),
                imageUrl = meta?.imageUrl,
                categoryName = meta?.categoryName?.ifBlank { "未分类" } ?: "未分类",
                warehouse = vipWarehouse,
                warehouseName = vipWarehouse,
                leadTimeDays = leadTimeDays,
                mainStock = mainStock,
                purchaseStock = purchaseStock,
                tmallStock = tmallStock,
                boxStock = boxStock,
                cloudStock = cloudStock,
                totalStock = totalStock,
                inTransitQty = inTransitQty,
                barcodeCount = alerts.size,
                outOfStockBarcodeCount = alerts.count { it.status == OUT_OF_STOCK },
                barcodeAlerts = alerts.filter { it.status != NORMAL },
                salesQty = agg.salesQty,
                platformSales = agg.byPlatform.entries
                    .sortedByDescending { it.value }
                    .map { StockoutPlatformSales(it.key.platform, it.key.shopName, it.value) },
                dailySales = dailySales,
                sellableDays = barcodeSellableDays ?: sellableDays,
                status = alertsSeverity(alerts)
            )
        }

        val excludedNoSalesCount = cellsByMsn.count { (key, cells) ->
            key !in salesByMsn && cells.values.sumOf { it.total } > 0
        }

        val calcCost = System.currentTimeMillis() - calcStarted
        val totalCost = System.currentTimeMillis() - started
        if (totalCost >= 800) {
            log.info(
                "断货预估构建较慢：窗口={}天 分仓={} 目录={}ms 查询={}ms 汇总={}ms 合计={}ms",
                windowDays, scope.code, dimsCost, queryCost, calcCost, totalCost
            )
        } else {
            log.debug(
                "断货预估构建：窗口={}天 分仓={} 目录={}ms 查询={}ms 汇总={}ms 合计={}ms",
                windowDays, scope.code, dimsCost, queryCost, calcCost, totalCost
            )
        }

        return BuiltForecast(
            scope = scope,
            rows = rows,
            cellsByMsn = cellsByMsn,
            salesByMsnBarcode = salesByMsnBarcode,
            sizeByBarcode = sizeByBarcode,
            alertsByMsn = alertsByMsn,
            excludedNoSalesCount = excludedNoSalesCount,
            statStart = bundle.statStart,
            statEnd = bundle.statEnd,
            boxImportedAt = bundle.boxImportedAt,
            cloudImportedAt = bundle.cloudImportedAt
        )
    }

    /**
     * 货号目录 / 条码归属 / 货期：全量读取后缓存，导入批次不变时不再重复查询。
     */
    private fun dimensions(): Dimensions {
        val version = cache.version()
        val now = System.currentTimeMillis()
        dimensions?.takeIf { it.version == version && it.createdAt + DIMENSION_TTL_MS > now }?.let { return it }
        synchronized(this) {
            val cached = dimensions
            val checkNow = System.currentTimeMillis()
            if (cached != null && cached.version == version && cached.createdAt + DIMENSION_TTL_MS > checkNow) {
                return cached
            }
            val msns = (mapper.selectDistinctMsns() + mapper.selectProductMsns()).distinct()
            val msnSet = HashSet(msns)
            val msnLengths = msns.asSequence()
                .map { it.length }
                .distinct()
                .sortedDescending()
                .toList()
            val skuMappings = mapper.selectSkuMappings()
            val productMappings = mapper.selectProductMappings()
            val productNameByMsn = (productMappings.asSequence() + skuMappings.asSequence())
                .filter { it.msn.isNotBlank() && it.productName.isNotBlank() }
                .associate { it.msn to it.productName }
            val leadTimeByOsn = mapper.selectProductLeadTimes()
                .filter { it.osn.isNotBlank() }
                .associate { it.osn to it.leadTimeDays }
            val supplierByMsn = mapper.selectMsnSuppliers()
                .filter { it.msn.isNotBlank() && it.supplier.isNotBlank() }
                .associate { it.msn to it.supplier }
            val loaded = Dimensions(
                version = version,
                createdAt = System.currentTimeMillis(),
                msnSet = msnSet,
                msnLengths = msnLengths,
                skuByBarcode = skuMappings.associateBy { it.barcode },
                productByBarcode = productMappings.associateBy { it.barcode },
                productNameByMsn = productNameByMsn,
                leadTimeByOsn = leadTimeByOsn,
                supplierByMsn = supplierByMsn
            )
            dimensions = loaded
            return loaded
        }
    }

    /**
     * 货号主数据（图片 / 品类）：按货号增量补查，绝大多数请求不再命中罗盘大表聚合。
     */
    private fun metaFor(msns: Collection<String>): Map<String, MsnSalesRow> {
        val current = metaCacheOrNew()
        val need = msns.filter {
            it.isNotBlank() && !current.byMsn.containsKey(it) && it !in current.absent
        }
        if (need.isEmpty()) return current.byMsn
        synchronized(current) {
            val pending = need.filter {
                !current.byMsn.containsKey(it) && it !in current.absent
            }
            pending.chunked(META_CHUNK_SIZE).forEach { chunk ->
                val found = mapper.selectMsnMeta(chunk)
                found.forEach { current.byMsn[it.msn] = it }
                val foundKeys = found.mapTo(HashSet(found.size)) { it.msn }
                chunk.filterNot { it in foundKeys }.forEach { current.absent += it }
            }
        }
        return current.byMsn
    }

    private fun metaCacheOrNew(): MsnMetaCache {
        val version = cache.version()
        val now = System.currentTimeMillis()
        val cached = metaCache
        if (cached != null && cached.version == version && cached.createdAt + META_TTL_MS > now) return cached
        synchronized(this) {
            val check = metaCache
            val checkNow = System.currentTimeMillis()
            if (check != null && check.version == version && check.createdAt + META_TTL_MS > checkNow) return check
            val fresh = MsnMetaCache(version, System.currentTimeMillis())
            metaCache = fresh
            return fresh
        }
    }

    /** 订单条码到货号：SKU/商品映射优先，其次最长货号前缀，最后回退订单款号 */
    private fun resolveSalesMsn(
        barcode: String,
        orderOsn: String,
        msnSet: Set<String>,
        msnLengths: List<Int>,
        skuByBarcode: Map<String, ProductBarcodeRow>,
        productByBarcode: Map<String, ProductBarcodeRow>
    ): String? {
        skuByBarcode[barcode]?.msn?.takeIf { it.isNotBlank() }?.let { return it }
        productByBarcode[barcode]?.msn?.takeIf { it.isNotBlank() }?.let { return it }
        resolveAgainst(barcode, msnSet, msnLengths)?.let { return it }
        if (orderOsn.isNotBlank()) return orderOsn
        skuByBarcode[barcode]?.osn?.takeIf { it.isNotBlank() }?.let { return it }
        return productByBarcode[barcode]?.osn?.takeIf { it.isNotBlank() }
    }

    /** 库存条码到货号：最长货号前缀，其次 SKU/商品映射 */
    private fun resolveStockMsn(
        barcode: String,
        msnSet: Set<String>,
        msnLengths: List<Int>,
        skuByBarcode: Map<String, ProductBarcodeRow>,
        productByBarcode: Map<String, ProductBarcodeRow>
    ): String? {
        resolveAgainst(barcode, msnSet, msnLengths)?.let { return it }
        skuByBarcode[barcode]?.msn?.takeIf { it.isNotBlank() }?.let { return it }
        return productByBarcode[barcode]?.msn?.takeIf { it.isNotBlank() }
    }

    /** 条码匹配最长的前缀，避免短货号误匹配 */
    private fun resolveAgainst(barcode: String, candidates: Set<String>, lengths: List<Int>): String? {
        for (len in lengths) {
            if (len > barcode.length) continue
            val candidate = barcode.substring(0, len)
            if (candidate in candidates) return candidate
        }
        return null
    }

    private fun startsWithAny(value: String, prefixes: List<String>): Boolean {
        for (prefix in prefixes) {
            if (value.startsWith(prefix)) return true
        }
        return false
    }

    /** 唯品会、爱库存按平台汇总，其余平台精确到店铺名称 */
    private fun shopLabel(platform: String, shopName: String): String {
        if (platform == "唯品会" || platform == "爱库存") return ""
        return shopName.trim()
    }

    private fun loadVipRules(): List<VipRule> =
        warehousePrefixMapper.selectList(null)
            .map { VipRule(it.prefix.trim(), it.warehouseName.trim()) }
            .filter { it.prefix.isNotEmpty() && it.warehouseName.isNotEmpty() }
            .distinctBy { it.prefix }
            .sortedByDescending { it.prefix.length }

    private fun vipWarehouse(msn: String, rules: List<VipRule>): String =
        rules.firstOrNull { msn.startsWith(it.prefix) }?.warehouseName ?: "未配置"

    private fun isVipMainStyle(msn: String, scope: VipScope, rules: List<VipRule>): Boolean {
        val warehouse = vipWarehouse(msn, rules)
        if (warehouse !in MAIN_VIP_SET) return false
        return scope.warehouseName == null || scope.warehouseName == warehouse
    }

    private fun parseScope(code: String?, rules: List<VipRule>): VipScope {
        val value = code?.trim()?.takeIf { it.isNotEmpty() } ?: ALL
        if (value == ALL) {
            val available = rules.map { it.warehouseName }.filter { it in MAIN_VIP_SET }.distinct()
            val names = if (available.isEmpty()) MAIN_VIP_WAREHOUSES else MAIN_VIP_WAREHOUSES.filter { it in available }
            return VipScope(ALL, "全部（${names.joinToString("+")}）", null)
        }
        val name = when {
            value.startsWith(VIP_PREFIX) -> value.removePrefix(VIP_PREFIX).trim()
            value == "MAIN" -> "主仓"
            value == "PURCHASE" -> "主仓（线下款）"
            else -> throw IllegalArgumentException("不支持的分仓：$value")
        }
        if (name !in MAIN_VIP_SET) throw IllegalArgumentException("仅支持主仓和主仓（线下款）：$value")
        return VipScope(VIP_PREFIX + name, name, name)
    }

    private fun validateWindow(days: Int): Int {
        if (days < 1 || days > 90) throw IllegalArgumentException("销量窗口需在 1-90 天之间")
        return days
    }

    /** 回货日期入参（yyyy-MM-dd），非法值忽略 */
    private fun parseArrivalDates(arrival: List<String>?): List<LocalDate> =
        arrival.orEmpty()
            .mapNotNull { value -> runCatching { LocalDate.parse(value.trim()) }.getOrNull() }
            .distinct()
            .sorted()

    /** 在途数量按条码汇总；arrivalDates 为空表示全部回货时间 */
    private fun inTransitTotals(arrivalDates: List<LocalDate>): Map<String, Int> {
        val sql = StringBuilder("SELECT barcode, SUM(qty) AS qty FROM inventory_in_transit")
        val args = mutableListOf<Any>()
        if (arrivalDates.isNotEmpty()) {
            sql.append(" WHERE expected_date IN (")
                .append(arrivalDates.joinToString(",") { "?" })
                .append(")")
            arrivalDates.forEach { args += java.sql.Date.valueOf(it) }
        }
        sql.append(" GROUP BY barcode")
        return jdbcTemplate.query(
            sql.toString(),
            { rs, _ -> rs.getString("barcode") to rs.getInt("qty") },
            *args.toTypedArray()
        ).toMap()
    }

    /** 列表与导出共用的行筛选：款号/货号逐项模糊，三级品类多选，字段间 AND、字段内 OR */
    private fun rowPredicate(
        keyword: String?,
        osn: List<String>?,
        msn: List<String>?,
        category: String?,
        remarkKeyword: String? = null,
        supplier: List<String>? = null,
        supplierCode: List<String>? = null,
        salesTier: List<String>? = null,
        clearance: Boolean? = null,
        tags: List<String>? = null
    ): (StockoutMsnRow) -> Boolean {
        val kw = keyword?.trim()?.takeIf { it.isNotEmpty() }?.lowercase()
        val osnFilters = normalizeFilters(osn)
        val msnFilters = normalizeFilters(msn)
        val cats = category
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            ?.takeIf { it.isNotEmpty() }
        val supplierFilters = normalizeExactFilters(supplier)
        val supplierCodeFilters = normalizeExactFilters(supplierCode)
        val tierFilter = SalesTierFilter.parse(salesTier)
        val productTags = normalizeExactFilters(tags)
        return { row ->
            matchesKeyword(row, kw) &&
                matchesAny(row.osn, osnFilters) &&
                matchesAny(row.msn, msnFilters) &&
                (cats == null || row.categoryName in cats) &&
                matchesRemark(row.remark, remarkKeyword) &&
                matchesSupplier(row.supplier, supplierFilters) &&
                (supplierCodeFilters == null || row.supplierCode in supplierCodeFilters) &&
                (tierFilter == null || tierFilter.matches(row)) &&
                (clearance == null || row.clearancePlanName.isNullOrBlank() != clearance) &&
                (productTags == null || productTags.all { it in row.productTags })
        }
    }

    /** 供应商筛选：`NONE` 表示未设置，可与具体供应商并选取并集 */
    private fun matchesSupplier(value: String, filters: List<String>?): Boolean {
        if (filters == null) return true
        val names = filters.filter { !it.equals(FILTER_NONE, ignoreCase = true) }
        if (value.isBlank()) return filters.size > names.size
        return value in names
    }

    /** 精确多值筛选：去空、去重，不按分隔符拆分（供应商名称可能含空格） */
    private fun normalizeExactFilters(values: List<String>?): List<String>? {
        val cleaned = values.orEmpty()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        return cleaned.takeIf { it.isNotEmpty() }
    }

    /** 备注筛选：模糊包含，忽略大小写；未填则不过滤 */
    private fun matchesRemark(remark: String, keyword: String?): Boolean {
        val kw = keyword?.trim()?.takeIf { it.isNotEmpty() } ?: return true
        return remark.contains(kw, ignoreCase = true)
    }

    /** 批量关键词：去空、去重、统一小写，供逐项模糊匹配 */
    private fun normalizeFilters(values: List<String>?): List<String>? {
        val cleaned = values.orEmpty()
            .flatMap { it.split(',', '，', ';', '；', '、', ' ', '\n', '\t') }
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()
        return cleaned.takeIf { it.isNotEmpty() }
    }

    private fun matchesAny(value: String, filters: List<String>?): Boolean {
        if (filters == null) return true
        val lower = value.lowercase()
        return filters.any { lower.contains(it) }
    }

    private fun matchesKeyword(row: StockoutMsnRow, keyword: String?): Boolean {
        if (keyword == null) return true
        return row.msn.lowercase().contains(keyword) ||
            row.osn.lowercase().contains(keyword) ||
            row.productName.lowercase().contains(keyword)
    }
}

/** 商品库中的款维度补货属性 */
internal data class ProductReplenishInfo(
    val productId: Long,
    val replenishable: Boolean,
    val replenishMoq: Int,
    val leadTimeDays: Int,
    val supplier: String = "",
    val supplierCode: String = "",
    val tags: List<String> = emptyList()
)

/** 断货预估页对商品库外款式的人工补货覆盖（NULL 表示该项未设置） */
internal data class ReplenishOverride(
    val replenishable: Boolean?,
    val leadTimeDays: Int?
)

/** 销售分层筛选：数字为销量分层（0 未计算），其余为附加分层标签，多选取并集 */
internal data class SalesTierFilter(
    val levels: Set<Int>,
    val tagNames: Set<String>
) {
    fun matches(row: StockoutMsnRow): Boolean {
        if (row.salesTier > 0 && row.salesTier in levels) return true
        if (row.salesTierTags.any { it in tagNames }) return true
        return 0 in levels && row.salesTier == 0
    }

    companion object {
        fun parse(values: List<String>?): SalesTierFilter? {
            val items = values.orEmpty()
                .flatMap { it.split(',', '，', ';', '；', '、', ' ', '\n', '\t') }
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            if (items.isEmpty()) return null
            val levels = items.mapNotNull { it.toIntOrNull() }
                .filter { it in 0..6 }
                .toSet()
            val tagNames = items.filter { it.toIntOrNull() == null }.toSet()
            if (levels.isEmpty() && tagNames.isEmpty()) return null
            return SalesTierFilter(levels, tagNames)
        }
    }
}
