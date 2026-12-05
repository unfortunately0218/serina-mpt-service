package com.soofashion.mpts.module.inventory.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.inventory.dao.CloudWarehouseStockMapper
import com.soofashion.mpts.module.inventory.dto.CloudStockImportResult
import com.soofashion.mpts.module.inventory.entity.CloudWarehouseStockEntity
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.Workbook
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import java.io.ByteArrayInputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ThreadLocalRandom
import java.util.zip.ZipInputStream

/**
 * 云仓库存导入服务（唯品会「常态剩余可售库存支持客退导出」）
 *
 * 支持两种输入：
 * - .zip：压缩包内可含一个或多个 Excel，逐个解析；
 * - .xlsx/.xls：直接解析。
 * 单个 Excel 的多个 sheet（如「第1页(共2页)」「第2页(共2页)」）会依次合并。
 * 快照语义：校验全部通过后整表覆盖。
 * 业务唯一键为「条码 + 分仓/门店」：同一商品会按分仓重复出现，不能再按条码全局去重。
 */
@Service
class CloudStockImportService(
    private val stockMapper: CloudWarehouseStockMapper
) {

    private val batchSize = 500

    /** 必填列（客退仓两列缺失时按 0 处理，兼容不支持客退的导出） */
    private val requiredHeaders = listOf("条码", "商品名称", "品牌名称", "分仓/门店", "剩余可售库存")

    @Transactional
    fun importExcel(
        file: MultipartFile,
        importedBy: String,
        onProgress: ((percent: Int, message: String) -> Unit)? = null
    ): CloudStockImportResult {
        val batchNo = newBatchNo()
        val errors = mutableListOf<String>()
        onProgress?.invoke(5, "正在解析文件（zip/Excel）…")
        val workbooks = try {
            openWorkbooks(file)
        } catch (e: Exception) {
            return CloudStockImportResult.failure(batchNo, listOf("无法解析 Excel 文件：${e.message}"))
        }

        try {
            var lastPercent = -1
            fun report(percent: Int, message: String) {
                val p = percent.coerceIn(0, 100)
                if (p != lastPercent) {
                    lastPercent = p
                    onProgress?.invoke(p, message)
                }
            }

            data class Row(
                val barcode: String,
                val productName: String,
                val brandName: String?,
                val branchName: String,
                val availableStock: Int,
                val southReturnStock: Int,
                val eastReturnStock: Int
            )

            val rows = mutableListOf<Row>()
            val seenKeys = mutableSetOf<String>()
            var skipped = 0
            var duplicateSkipped = 0
            val formatter = DataFormatter()
            val totalForProgress = workbooks.sumOf { wb ->
                (0 until wb.numberOfSheets).sumOf { idx -> wb.getSheetAt(idx).lastRowNum.coerceAtLeast(0) }
            }.coerceAtLeast(1)
            var processed = 0
            report(10, "正在校验数据…")

            for (workbook in workbooks) {
                for (sheetIdx in 0 until workbook.numberOfSheets) {
                    val sheet = workbook.getSheetAt(sheetIdx)
                    if (sheet.physicalNumberOfRows == 0) continue
                    val headerRow = sheet.getRow(0) ?: continue
                    val headerMap = mutableMapOf<String, Int>()
                    for ((idx, cell) in headerRow.iterator().withIndex()) {
                        val name = formatter.formatCellValue(cell).trim()
                        if (name.isNotBlank()) headerMap[name] = idx
                    }

                    val missing = requiredHeaders.filter { it !in headerMap }
                    if (missing.isNotEmpty()) {
                        errors += "工作表「${sheet.sheetName}」缺少必需列：${missing.joinToString("、")}"
                        continue
                    }

                    for (i in 1..sheet.lastRowNum) {
                        processed++
                        if (processed % 100 == 0) {
                            report(10 + processed * 60 / totalForProgress, "正在校验数据（$processed/$totalForProgress）")
                        }
                        val row = sheet.getRow(i) ?: continue
                        val rowNum = i + 1
                        fun cell(idx: Int?): String? =
                            if (idx != null) {
                                row.getCell(idx)?.let { formatter.formatCellValue(it).trim() }?.ifEmpty { null }
                            } else null

                        val lastCell = row.lastCellNum.toInt().coerceAtLeast(0)
                        val allBlank = (0 until lastCell).all {
                            row.getCell(it)?.let { c -> formatter.formatCellValue(c).trim() }.isNullOrEmpty()
                        }
                        if (allBlank) {
                            skipped++
                            continue
                        }

                        val label = "「${sheet.sheetName}」第${rowNum}行"
                        val barcode = cell(headerMap["条码"])
                        val branchName = cell(headerMap["分仓/门店"])

                        if (barcode == null) errors += "$label：条码为空"
                        if (branchName == null) errors += "$label：分仓/门店为空"
                        if (barcode == null) continue

                        // 同一商品按分仓重复是正常结构；仅在「条码+分仓」完全相同时去重，保留首次出现
                        val rowKey = "$barcode\u0000${branchName.orEmpty()}"
                        if (!seenKeys.add(rowKey)) {
                            duplicateSkipped++
                            continue
                        }

                        fun parseIntField(raw: String?, field: String): Int = when {
                            raw.isNullOrBlank() || raw == "-" -> 0
                            else -> raw.toIntOrNull() ?: raw.toBigDecimalOrNull()?.toInt()
                                ?: run {
                                    errors += "$label：$field 不是整数：$raw"
                                    0
                                }
                        }

                        rows += Row(
                            barcode = barcode,
                            productName = cell(headerMap["商品名称"]) ?: "",
                            brandName = cell(headerMap["品牌名称"]),
                            branchName = branchName ?: "",
                            availableStock = parseIntField(cell(headerMap["剩余可售库存"]), "剩余可售库存"),
                            southReturnStock = parseIntField(cell(headerMap["华南客退仓可售"]), "华南客退仓可售"),
                            eastReturnStock = parseIntField(cell(headerMap["华东客退仓可售"]), "华东客退仓可售")
                        )
                    }
                }
            }

            if (rows.isEmpty() && errors.isEmpty()) {
                return CloudStockImportResult.failure(batchNo, listOf("Excel 中没有数据行"))
            }
            if (errors.isNotEmpty()) {
                return CloudStockImportResult.failure(batchNo, errors)
            }

            // ===== 整表覆盖写入 =====
            report(72, "校验通过，正在清空旧库存…")
            stockMapper.delete(QueryWrapper<CloudWarehouseStockEntity>())
            report(75, "正在写入 ${rows.size} 行…")
            val importedAt = LocalDateTime.now()
            val entities = rows.map { r ->
                CloudWarehouseStockEntity(
                    barcode = r.barcode,
                    productName = r.productName,
                    brandName = r.brandName,
                    branchName = r.branchName,
                    availableStock = r.availableStock,
                    southReturnStock = r.southReturnStock,
                    eastReturnStock = r.eastReturnStock,
                    batchNo = batchNo,
                    importedAt = importedAt,
                    importedBy = importedBy
                )
            }
            var written = 0
            entities.chunked(batchSize).forEach { chunk ->
                stockMapper.batchInsert(chunk)
                written += chunk.size
                report(75 + written * 23 / entities.size, "正在写入（$written/${entities.size}）")
            }
            report(100, "导入完成")

            return CloudStockImportResult(
                success = true,
                batchNo = batchNo,
                totalRows = rows.size + duplicateSkipped,
                imported = rows.size,
                skipped = skipped + duplicateSkipped,
                message = "导入完成：覆盖写入 ${rows.size} 行，跳过空行 $skipped 行、重复行 $duplicateSkipped 行"
            )
        } finally {
            workbooks.forEach { runCatching { it.close() } }
        }
    }

    /**
     * 打开上传文件为 Workbook 列表：zip 解包内全部 Excel，或直接打开单个 Excel。
     */
    private fun openWorkbooks(file: MultipartFile): List<Workbook> {
        val bytes = file.inputStream.use { it.readAllBytes() }
        val fileName = file.originalFilename?.lowercase() ?: ""
        if (!fileName.endsWith(".zip")) {
            return listOf(WorkbookFactory.create(ByteArrayInputStream(bytes)))
        }

        val books = mutableListOf<Workbook>()
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val entryName = entry.name.substringAfterLast('/').lowercase()
                    if (!entry.isDirectory &&
                        (entryName.endsWith(".xlsx") || entryName.endsWith(".xls")) &&
                        !entryName.startsWith("~$")
                    ) {
                        books += WorkbookFactory.create(ByteArrayInputStream(zis.readAllBytes()))
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        } catch (e: Exception) {
            books.forEach { runCatching { it.close() } }
            throw e
        }
        if (books.isEmpty()) {
            throw IllegalArgumentException("压缩包内未找到 Excel 文件（.xlsx/.xls）")
        }
        return books
    }

    /** 批次号：S + yyyyMMddHHmmss + 3 位随机 */
    private fun newBatchNo(): String {
        val ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
        val rand = ThreadLocalRandom.current().nextInt(0, 1000).toString().padStart(3, '0')
        return "S$ts$rand"
    }
}
