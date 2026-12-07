package com.soofashion.mpts.module.inventory.service

import com.soofashion.mpts.common.excel.ExcelSheetHandler
import com.soofashion.mpts.common.excel.ExcelStreamReader
import com.soofashion.mpts.module.inventory.dao.WarehouseBoxStockMapper
import com.soofashion.mpts.module.inventory.dto.BoxStockImportResult
import com.soofashion.mpts.module.inventory.entity.WarehouseBoxStockEntity
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ThreadLocalRandom

/**
 * 箱及仓位库存导入服务（仓库导出的「箱及仓位库存」Excel）
 *
 * 快照语义：整表覆盖。校验全部通过后先清空 warehouse_box_stock 再批量写入，
 * 保证表内始终是最近一次导出的完整库存。业务唯一键 (系统箱号, 商品编码)。
 *
 * 内存：文件落临时文件，POI 事件流两遍解析（校验 → 写入），内存里只保留一个批次。
 */
@Service
class BoxStockImportService(
    private val boxStockMapper: WarehouseBoxStockMapper
) {

    private val log = LoggerFactory.getLogger(BoxStockImportService::class.java)

    private val batchSize = 500

    private val maxErrors = 200

    /** 必填列（其余列缺失使用默认值/空） */
    private val requiredHeaders = listOf("库存类型", "商品编码", "名称", "数量", "仓位", "所在仓库", "系统箱号")

    private val dateTimeFormats = listOf(
        DateTimeFormatter.ofPattern("yyyy/M/d H:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy-M-d H:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy/M/d H:mm"),
        DateTimeFormatter.ofPattern("yyyy-M-d H:mm"),
        DateTimeFormatter.ofPattern("yyyy/M/d"),
        DateTimeFormatter.ofPattern("yyyy-M-d")
    )

    @Transactional
    fun importExcel(
        file: MultipartFile,
        importedBy: String,
        onProgress: ((percent: Int, message: String) -> Unit)? = null
    ): BoxStockImportResult {
        val batchNo = newBatchNo()
        onProgress?.invoke(3, "正在读取 Excel…")

        val tempDir = try {
            Files.createTempDirectory("mpts-box-stock-")
        } catch (e: Exception) {
            return BoxStockImportResult.failure(batchNo, listOf("无法创建临时目录：${e.message}"))
        }

        try {
            val tempFile = tempDir.resolve("box-stock.xlsx")
            try {
                file.inputStream.use { input -> Files.newOutputStream(tempFile).use { input.copyTo(it) } }
            } catch (e: Exception) {
                return BoxStockImportResult.failure(batchNo, listOf("无法读取上传文件：${e.message}"))
            }

            var lastPercent = -1
            fun report(percent: Int, message: String) {
                val p = percent.coerceIn(0, 100)
                if (p != lastPercent) {
                    lastPercent = p
                    onProgress?.invoke(p, message)
                }
            }

            val errors = ArrayList<String>()
            var errorCount = 0
            fun addError(message: String) {
                errorCount++
                if (errors.size < maxErrors) errors += message
            }

            var header: Map<String, Int> = emptyMap()
            var headerError: String? = null

            // ===== 第一遍：流式校验 =====
            report(10, "正在校验数据…")
            val seenKeys = HashSet<String>()
            var skipped = 0
            var totalRows = 0

            try {
                ExcelStreamReader.scan(tempFile, allSheets = false, handler = object : ExcelSheetHandler {
                    override fun onHeader(sheetName: String, headerMap: Map<String, Int>) {
                        header = headerMap
                        val missing = requiredHeaders.filter { it !in headerMap }
                        headerError = if (headerMap.isEmpty()) {
                            "Excel 缺少表头行"
                        } else if (missing.isNotEmpty()) {
                            "缺少必需列：${missing.joinToString("、")}"
                        } else null
                    }

                    override fun onRow(sheetName: String, rowNum: Int, values: Array<String?>) {
                        if (headerError != null) return
                        if (isBlankRow(header, values)) {
                            skipped++
                            return
                        }
                        val row = parseRow(rowNum, header, values, seenKeys, { addError(it) }) ?: return
                        totalRows++
                    }
                })
            } catch (e: Exception) {
                log.warn("箱及仓位库存 Excel 解析失败", e)
                return BoxStockImportResult.failure(batchNo, listOf("无法解析 Excel 文件：${e.message}"))
            }

            headerError?.let { return BoxStockImportResult.failure(batchNo, listOf(it)) }
            if (errorCount > 0) {
                val message = if (errorCount > errors.size) {
                    "校验未通过，共 $errorCount 处错误（仅展示前 ${errors.size} 条），未写入"
                } else {
                    "校验未通过，共 $errorCount 处错误，未写入"
                }
                return BoxStockImportResult(
                    success = false,
                    batchNo = batchNo,
                    message = message,
                    errors = errors
                )
            }
            if (totalRows == 0) {
                return BoxStockImportResult.failure(batchNo, listOf("Excel 中没有数据行"))
            }

            // ===== 第二遍：流式写入（整表覆盖） =====
            report(58, "校验通过，正在清空旧库存…")
            boxStockMapper.clearAll()
            report(62, "正在写入 $totalRows 行…")

            val importedAt = LocalDateTime.now()
            val pending = ArrayList<WarehouseBoxStockEntity>(batchSize)
            val seenKeys2 = HashSet<String>()
            var written = 0

            fun flush() {
                if (pending.isEmpty()) return
                boxStockMapper.batchInsert(pending)
                written += pending.size
                pending.clear()
                report(62 + written * 36 / totalRows, "正在写入（$written/$totalRows）")
            }

            ExcelStreamReader.scan(tempFile, allSheets = false, handler = object : ExcelSheetHandler {
                override fun onHeader(sheetName: String, headerMap: Map<String, Int>) {
                    header = headerMap
                }

                override fun onRow(sheetName: String, rowNum: Int, values: Array<String?>) {
                    if (isBlankRow(header, values)) return
                    val row = parseRow(rowNum, header, values, seenKeys2, {}) ?: return
                    pending += WarehouseBoxStockEntity(
                        stockType = row.stockType,
                        boxNo = row.boxNo,
                        productCode = row.productCode,
                        nationalCode = row.nationalCode,
                        styleCode = row.styleCode,
                        supplierStyleNo = row.supplierStyleNo,
                        supplierProductCode = row.supplierProductCode,
                        productName = row.productName,
                        productTag = row.productTag,
                        colorSpec = row.colorSpec,
                        quantity = row.quantity,
                        totalVolume = row.totalVolume,
                        reservedQty = row.reservedQty,
                        standardBoxQty = row.standardBoxQty,
                        location = row.location,
                        locationGroup = row.locationGroup,
                        warehouseName = row.warehouseName,
                        sourceCreatedAt = row.sourceCreatedAt,
                        sourceCreator = row.sourceCreator,
                        sourceModifiedAt = row.sourceModifiedAt,
                        boundOutboundNo = row.boundOutboundNo,
                        unitPrice = row.unitPrice,
                        amount = row.amount,
                        supplierName = row.supplierName,
                        systemBoxNo = row.systemBoxNo,
                        batchNo = batchNo,
                        importedAt = importedAt,
                        importedBy = importedBy
                    )
                    if (pending.size >= batchSize) flush()
                }
            })
            flush()
            report(100, "导入完成")

            log.info("箱及仓位库存导入完成：批次={} 写入={} 跳过空行={}", batchNo, written, skipped)
            return BoxStockImportResult(
                success = true,
                batchNo = batchNo,
                totalRows = written,
                imported = written,
                skipped = skipped,
                message = "导入完成：覆盖写入 $written 行，跳过空行 $skipped"
            )
        } finally {
            runCatching {
                if (Files.exists(tempDir)) {
                    Files.walk(tempDir).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
                }
            }
        }
    }

    private data class ParsedRow(
        val stockType: String,
        val boxNo: String?,
        val productCode: String,
        val nationalCode: String?,
        val styleCode: String?,
        val supplierStyleNo: String?,
        val supplierProductCode: String?,
        val productName: String,
        val productTag: String?,
        val colorSpec: String?,
        val quantity: Int,
        val totalVolume: BigDecimal?,
        val reservedQty: Int,
        val standardBoxQty: Int?,
        val location: String?,
        val locationGroup: String?,
        val warehouseName: String,
        val sourceCreatedAt: LocalDateTime?,
        val sourceCreator: String?,
        val sourceModifiedAt: LocalDateTime?,
        val boundOutboundNo: String?,
        val unitPrice: BigDecimal?,
        val amount: BigDecimal?,
        val supplierName: String?,
        val systemBoxNo: String
    )

    private fun isBlankRow(header: Map<String, Int>, values: Array<String?>): Boolean =
        header.values.none { idx -> !values.getOrNull(idx).isNullOrBlank() }

    private fun parseRow(
        rowNum: Int,
        header: Map<String, Int>,
        values: Array<String?>,
        seenKeys: MutableSet<String>,
        addError: (String) -> Unit
    ): ParsedRow? {
        fun cell(name: String): String? =
            header[name]?.let { idx -> values.getOrNull(idx)?.trim()?.ifEmpty { null } }

        val label = "第${rowNum + 1}行"
        val stockType = cell("库存类型")
        val productCode = cell("商品编码")
        val productName = cell("名称")
        val quantityRaw = cell("数量")
        val warehouseName = cell("所在仓库")
        val systemBoxNo = cell("系统箱号")

        if (productCode == null) addError("$label：商品编码为空")
        if (systemBoxNo == null) addError("$label：系统箱号为空")
        if (productCode == null || systemBoxNo == null) return null

        val key = "$systemBoxNo|$productCode"
        if (!seenKeys.add(key)) {
            addError("$label：系统箱号+商品编码重复：$key")
        }

        fun parseIntField(raw: String?, field: String, default: Int = 0): Int = when {
            raw.isNullOrBlank() -> default
            else -> raw.toIntOrNull() ?: raw.toBigDecimalOrNull()?.toInt()
                ?: run {
                    addError("$label：$field 不是整数：$raw")
                    default
                }
        }

        fun parseIntOrNull(raw: String?, field: String): Int? = when {
            raw.isNullOrBlank() -> null
            else -> raw.toIntOrNull() ?: raw.toBigDecimalOrNull()?.toInt()
                ?: run {
                    addError("$label：$field 不是整数：$raw")
                    null
                }
        }

        fun parseDecimal(raw: String?, field: String): BigDecimal? = when {
            raw.isNullOrBlank() -> null
            else -> raw.toBigDecimalOrNull()
                ?: run {
                    addError("$label：$field 不是数字：$raw")
                    null
                }
        }

        fun parseDate(raw: String?, field: String): LocalDateTime? {
            if (raw.isNullOrBlank()) return null
            for (fmt in dateTimeFormats) {
                runCatching { return LocalDateTime.parse(raw, fmt) }
                runCatching { return LocalDate.parse(raw, fmt).atStartOfDay() }
            }
            addError("$label：$field 格式非法：$raw")
            return null
        }

        return ParsedRow(
            stockType = stockType ?: "",
            boxNo = cell("箱号"),
            productCode = productCode,
            nationalCode = cell("国标码"),
            styleCode = cell("款式编码"),
            supplierStyleNo = cell("供应商商品款号"),
            supplierProductCode = cell("供应商商品编码"),
            productName = productName ?: "",
            productTag = cell("商品标签"),
            colorSpec = cell("颜色及规格"),
            quantity = parseIntField(quantityRaw, "数量"),
            totalVolume = parseDecimal(cell("总体积(cm³)"), "总体积(cm³)"),
            reservedQty = parseIntField(cell("批次预占数"), "批次预占数"),
            standardBoxQty = parseIntOrNull(cell("标准装箱数"), "标准装箱数"),
            location = cell("仓位"),
            locationGroup = cell("仓位分组"),
            warehouseName = warehouseName ?: "",
            sourceCreatedAt = parseDate(cell("创建日期"), "创建日期"),
            sourceCreator = cell("创建人"),
            sourceModifiedAt = parseDate(cell("修改日期"), "修改日期"),
            boundOutboundNo = cell("绑定出库单号"),
            unitPrice = parseDecimal(cell("单价"), "单价"),
            amount = parseDecimal(cell("金额"), "金额"),
            supplierName = cell("普通商品资料供应商"),
            systemBoxNo = systemBoxNo
        )
    }

    /** 批次号：B + yyyyMMddHHmmss + 3 位随机 */
    private fun newBatchNo(): String {
        val ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
        val rand = ThreadLocalRandom.current().nextInt(0, 1000).toString().padStart(3, '0')
        return "B$ts$rand"
    }
}
