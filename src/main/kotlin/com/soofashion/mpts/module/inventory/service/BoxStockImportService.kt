package com.soofashion.mpts.module.inventory.service

import com.soofashion.mpts.module.inventory.dao.WarehouseBoxStockMapper
import com.soofashion.mpts.module.inventory.dto.BoxStockImportResult
import com.soofashion.mpts.module.inventory.entity.WarehouseBoxStockEntity
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ThreadLocalRandom

/**
 * 箱及仓位库存导入服务（仓库导出的「箱及仓位库存」Excel）
 *
 * 快照语义：整表覆盖。校验全部通过后先清空 warehouse_box_stock 再批量写入，
 * 保证表内始终是最近一次导出的完整库存。业务唯一键 (系统箱号, 商品编码)。
 */
@Service
class BoxStockImportService(
    private val boxStockMapper: WarehouseBoxStockMapper
) {

    private val batchSize = 500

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
        val errors = mutableListOf<String>()
        onProgress?.invoke(3, "正在读取 Excel…")
        val workbook = try {
            WorkbookFactory.create(file.inputStream)
        } catch (e: Exception) {
            return BoxStockImportResult.failure(batchNo, listOf("无法解析 Excel 文件：${e.message}"))
        }

        try {
            val sheet = workbook.getSheetAt(0)
            val headerRow = sheet.getRow(0)
                ?: return BoxStockImportResult.failure(batchNo, listOf("Excel 缺少表头行"))
            val headerMap = mutableMapOf<String, Int>()
            val formatter = DataFormatter()
            for ((idx, cell) in headerRow.iterator().withIndex()) {
                val name = formatter.formatCellValue(cell).trim()
                if (name.isNotBlank()) headerMap[name] = idx
            }

            val missing = requiredHeaders.filter { it !in headerMap }
            if (missing.isNotEmpty()) {
                return BoxStockImportResult.failure(batchNo, listOf("缺少必需列：${missing.joinToString("、")}"))
            }

            var lastPercent = -1
            fun report(percent: Int, message: String) {
                val p = percent.coerceIn(0, 100)
                if (p != lastPercent) {
                    lastPercent = p
                    onProgress?.invoke(p, message)
                }
            }

            report(10, "正在校验数据…")
            data class Row(
                val rowNum: Int,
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

            val rows = mutableListOf<Row>()
            val seenKeys = mutableSetOf<String>()
            var skipped = 0
            val totalForProgress = sheet.lastRowNum.coerceAtLeast(1)

            for (i in 1..sheet.lastRowNum) {
                if (i % 100 == 0) {
                    report(10 + i * 60 / totalForProgress, "正在校验数据（$i/$totalForProgress）")
                }
                val row = sheet.getRow(i) ?: continue
                val rowNum = i + 1
                fun cell(idx: Int?): String? =
                    if (idx != null) row.getCell(idx)?.let { formatter.formatCellValue(it).trim() }?.ifEmpty { null } else null

                // 全空行跳过
                val lastCell = row.lastCellNum.toInt().coerceAtLeast(0)
                val allBlank = (0 until lastCell).all { row.getCell(it)?.let { formatter.formatCellValue(it).trim() }.isNullOrEmpty() }
                if (allBlank) {
                    skipped++
                    continue
                }

                val stockType = cell(headerMap["库存类型"])
                val productCode = cell(headerMap["商品编码"])
                val productName = cell(headerMap["名称"])
                val quantityRaw = cell(headerMap["数量"])
                val warehouseName = cell(headerMap["所在仓库"])
                val systemBoxNo = cell(headerMap["系统箱号"])

                if (productCode == null) errors += "第${rowNum}行：商品编码为空"
                if (systemBoxNo == null) errors += "第${rowNum}行：系统箱号为空"
                if (productCode == null || systemBoxNo == null) continue

                val key = "$systemBoxNo|$productCode"
                if (!seenKeys.add(key)) {
                    errors += "第${rowNum}行：系统箱号+商品编码重复：$key"
                }

                fun parseIntField(raw: String?, field: String, default: Int = 0): Int = when {
                    raw.isNullOrBlank() -> default
                    else -> raw.toIntOrNull() ?: raw.toBigDecimalOrNull()?.toInt()
                        ?: run {
                            errors += "第${rowNum}行：$field 不是整数：$raw"
                            default
                        }
                }

                fun parseIntOrNull(raw: String?, field: String): Int? = when {
                    raw.isNullOrBlank() -> null
                    else -> raw.toIntOrNull() ?: raw.toBigDecimalOrNull()?.toInt()
                        ?: run {
                            errors += "第${rowNum}行：$field 不是整数：$raw"
                            null
                        }
                }

                fun parseDecimal(raw: String?, field: String): BigDecimal? = when {
                    raw.isNullOrBlank() -> null
                    else -> raw.toBigDecimalOrNull()
                        ?: run {
                            errors += "第${rowNum}行：$field 不是数字：$raw"
                            null
                        }
                }

                fun parseDate(raw: String?, field: String): LocalDateTime? {
                    if (raw.isNullOrBlank()) return null
                    for (fmt in dateTimeFormats) {
                        runCatching { return LocalDateTime.parse(raw, fmt) }
                        runCatching { return LocalDate.parse(raw, fmt).atStartOfDay() }
                    }
                    errors += "第${rowNum}行：$field 格式非法：$raw"
                    return null
                }

                rows += Row(
                    rowNum = rowNum,
                    stockType = stockType ?: "",
                    boxNo = cell(headerMap["箱号"]),
                    productCode = productCode,
                    nationalCode = cell(headerMap["国标码"]),
                    styleCode = cell(headerMap["款式编码"]),
                    supplierStyleNo = cell(headerMap["供应商商品款号"]),
                    supplierProductCode = cell(headerMap["供应商商品编码"]),
                    productName = productName ?: "",
                    productTag = cell(headerMap["商品标签"]),
                    colorSpec = cell(headerMap["颜色及规格"]),
                    quantity = parseIntField(quantityRaw, "数量"),
                    totalVolume = parseDecimal(cell(headerMap["总体积(cm³)"]), "总体积(cm³)"),
                    reservedQty = parseIntField(cell(headerMap["批次预占数"]), "批次预占数"),
                    standardBoxQty = parseIntOrNull(cell(headerMap["标准装箱数"]), "标准装箱数"),
                    location = cell(headerMap["仓位"]),
                    locationGroup = cell(headerMap["仓位分组"]),
                    warehouseName = warehouseName ?: "",
                    sourceCreatedAt = parseDate(cell(headerMap["创建日期"]), "创建日期"),
                    sourceCreator = cell(headerMap["创建人"]),
                    sourceModifiedAt = parseDate(cell(headerMap["修改日期"]), "修改日期"),
                    boundOutboundNo = cell(headerMap["绑定出库单号"]),
                    unitPrice = parseDecimal(cell(headerMap["单价"]), "单价"),
                    amount = parseDecimal(cell(headerMap["金额"]), "金额"),
                    supplierName = cell(headerMap["普通商品资料供应商"]),
                    systemBoxNo = systemBoxNo
                )
            }

            if (rows.isEmpty() && errors.isEmpty()) {
                return BoxStockImportResult.failure(batchNo, listOf("Excel 中没有数据行"))
            }
            if (errors.isNotEmpty()) {
                return BoxStockImportResult.failure(batchNo, errors)
            }

            // ===== 第二遍：整表覆盖写入 =====
            report(72, "校验通过，正在清空旧库存…")
            boxStockMapper.clearAll()
            report(75, "正在写入 ${rows.size} 行…")
            val importedAt = LocalDateTime.now()
            val entities = rows.map { r ->
                WarehouseBoxStockEntity(
                    stockType = r.stockType,
                    boxNo = r.boxNo,
                    productCode = r.productCode,
                    nationalCode = r.nationalCode,
                    styleCode = r.styleCode,
                    supplierStyleNo = r.supplierStyleNo,
                    supplierProductCode = r.supplierProductCode,
                    productName = r.productName,
                    productTag = r.productTag,
                    colorSpec = r.colorSpec,
                    quantity = r.quantity,
                    totalVolume = r.totalVolume,
                    reservedQty = r.reservedQty,
                    standardBoxQty = r.standardBoxQty,
                    location = r.location,
                    locationGroup = r.locationGroup,
                    warehouseName = r.warehouseName,
                    sourceCreatedAt = r.sourceCreatedAt,
                    sourceCreator = r.sourceCreator,
                    sourceModifiedAt = r.sourceModifiedAt,
                    boundOutboundNo = r.boundOutboundNo,
                    unitPrice = r.unitPrice,
                    amount = r.amount,
                    supplierName = r.supplierName,
                    systemBoxNo = r.systemBoxNo,
                    batchNo = batchNo,
                    importedAt = importedAt,
                    importedBy = importedBy
                )
            }

            var written = 0
            entities.chunked(batchSize).forEach { chunk ->
                boxStockMapper.batchInsert(chunk)
                written += chunk.size
                report(75 + written * 23 / entities.size, "正在写入（$written/${entities.size}）")
            }
            report(100, "导入完成")

            return BoxStockImportResult(
                success = true,
                batchNo = batchNo,
                totalRows = rows.size,
                imported = rows.size,
                skipped = skipped,
                message = "导入完成：覆盖写入 ${rows.size} 行，跳过空行 $skipped"
            )
        } finally {
            workbook.close()
        }
    }

    /** 批次号：B + yyyyMMddHHmmss + 3 位随机 */
    private fun newBatchNo(): String {
        val ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
        val rand = ThreadLocalRandom.current().nextInt(0, 1000).toString().padStart(3, '0')
        return "B$ts$rand"
    }
}
