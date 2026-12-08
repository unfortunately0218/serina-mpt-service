package com.soofashion.mpts.module.inventory.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.common.excel.ExcelSheetHandler
import com.soofashion.mpts.common.excel.ExcelStreamReader
import com.soofashion.mpts.common.excel.ZipExcelExtractor
import com.soofashion.mpts.module.inventory.dao.CloudWarehouseStockMapper
import com.soofashion.mpts.module.inventory.dto.CloudStockImportResult
import com.soofashion.mpts.module.inventory.entity.CloudWarehouseStockEntity
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ThreadLocalRandom
import java.util.zip.ZipFile
import kotlin.io.path.inputStream

/**
 * 云仓库存导入服务（唯品会「常态剩余可售库存支持客退导出」）
 *
 * 支持两种输入：
 * - .zip：压缩包内可含一个或多个 Excel，逐个解析；
 * - .xlsx/.xls：直接解析。
 * 单个 Excel 的多个 sheet（如「第1页(共2页)」「第2页(共2页)」）会依次合并。
 * 快照语义：校验全部通过后整表覆盖。
 * 业务唯一键为「条码 + 分仓/门店」：同一商品会按分仓重复出现，不能再按条码全局去重。
 *
 * 内存：上传文件先落临时文件，解析走 POI 事件流（两遍：校验 → 写入），
 * 任意时刻内存里只有一个批次，与文件行数无关，避免大表把服务打挂。
 */
@Service
class CloudStockImportService(
    private val stockMapper: CloudWarehouseStockMapper
) {

    private val log = LoggerFactory.getLogger(CloudStockImportService::class.java)

    private val batchSize = 500

    private val maxErrors = 200

    /** 必填列（客退仓两列缺失时按 0 处理，兼容不支持客退的导出） */
    private val requiredHeaders = listOf("条码", "商品名称", "品牌名称", "分仓/门店", "剩余可售库存")

    @Transactional
    fun importExcel(
        file: MultipartFile,
        importedBy: String,
        replaceAll: Boolean = true,
        onProgress: ((percent: Int, message: String) -> Unit)? = null
    ): CloudStockImportResult {
        val batchNo = newBatchNo()
        onProgress?.invoke(5, "正在解压文件…")

        val tempDir = try {
            Files.createTempDirectory("mpts-cloud-stock-")
        } catch (e: Exception) {
            return CloudStockImportResult.failure(batchNo, listOf("无法创建临时目录：${e.message}"))
        }

        try {
            val excelFiles = try {
                extractExcelFiles(file, tempDir)
            } catch (e: Exception) {
                return CloudStockImportResult.failure(batchNo, listOf("文件解析失败：${e.message}"))
            }
            if (excelFiles.isEmpty()) {
                return CloudStockImportResult.failure(batchNo, listOf("压缩包内未找到 Excel 文件（.xlsx/.xls）"))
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

            // ===== 第一遍：流式校验，不保留行数据 =====
            report(10, "正在校验数据…")
            val seenKeys = HashSet<String>()
            var duplicateSkipped = 0
            var blankSkipped = 0
            var totalRows = 0

            scanFiles(excelFiles, { addError(it) }) { sheetName, header, rowNum, values ->
                if (isBlankRow(header, values)) {
                    blankSkipped++
                    return@scanFiles
                }
                val row = parseRow(sheetName, rowNum, header, values, seenKeys, { addError(it) })
                    ?: return@scanFiles
                if (row.duplicated) duplicateSkipped++ else totalRows++
            }
            report(55, "校验完成，共 $totalRows 行")

            if (errorCount > 0) {
                val message = if (errorCount > errors.size) {
                    "校验未通过，共 $errorCount 处错误（仅展示前 ${errors.size} 条），未写入"
                } else {
                    "校验未通过，共 $errorCount 处错误，未写入"
                }
                return CloudStockImportResult(
                    success = false,
                    batchNo = batchNo,
                    message = message,
                    errors = errors
                )
            }
            if (totalRows == 0) {
                return CloudStockImportResult.failure(batchNo, listOf("Excel 中没有数据行"))
            }

            // ===== 第二遍：再次流式读取，逐批写入（清空导入覆盖 / 更新导入 upsert） =====
            if (replaceAll) {
                report(58, "校验通过，正在清空旧库存…")
                stockMapper.delete(QueryWrapper<CloudWarehouseStockEntity>())
                report(62, "正在写入 $totalRows 行…")
            } else {
                report(58, "校验通过，正在更新库存…")
            }

            val importedAt = LocalDateTime.now()
            val pending = ArrayList<CloudWarehouseStockEntity>(batchSize)
            val seenKeys2 = HashSet<String>()
            val writeErrors = ArrayList<String>()
            var written = 0
            var skippedInWrite = 0

            fun flush() {
                if (pending.isEmpty()) return
                if (replaceAll) {
                    stockMapper.batchInsert(pending)
                } else {
                    stockMapper.batchUpsert(pending)
                }
                written += pending.size
                pending.clear()
                val action = if (replaceAll) "正在写入" else "正在更新"
                report(62 + written * 36 / totalRows, "$action（$written/$totalRows）")
            }

            scanFiles(excelFiles, { writeErrors.add(it) }) { sheetName, header, rowNum, values ->
                if (isBlankRow(header, values)) return@scanFiles
                val row = parseRow(sheetName, rowNum, header, values, seenKeys2, writeErrors::add)
                    ?: return@scanFiles
                if (row.duplicated) {
                    skippedInWrite++
                    return@scanFiles
                }
                pending += CloudWarehouseStockEntity(
                    barcode = row.barcode,
                    productName = row.productName,
                    brandName = row.brandName,
                    branchName = row.branchName,
                    availableStock = row.availableStock,
                    southReturnStock = row.southReturnStock,
                    eastReturnStock = row.eastReturnStock,
                    batchNo = batchNo,
                    importedAt = importedAt,
                    importedBy = importedBy
                )
                if (pending.size >= batchSize) flush()
            }
            flush()
            report(100, "导入完成")

            log.info(
                "云仓库存导入完成：批次={} 模式={} 写入={} 跳过空行={} 重复行={}",
                batchNo, if (replaceAll) "清空导入" else "更新导入",
                written, blankSkipped, duplicateSkipped
            )
            return CloudStockImportResult(
                success = true,
                batchNo = batchNo,
                totalRows = written + skippedInWrite,
                imported = written,
                skipped = blankSkipped + duplicateSkipped,
                message = if (replaceAll) {
                    "导入完成：覆盖写入 $written 行，跳过空行 $blankSkipped 行、重复行 $duplicateSkipped 行"
                } else {
                    "更新导入完成：写入/更新 $written 行，跳过空行 $blankSkipped 行、重复行 $duplicateSkipped 行（未在文件中的旧库存保留）"
                }
            )
        } finally {
            deleteRecursively(tempDir)
        }
    }

    /** 解析出的单行（duplicated=true 表示与前面行同「条码+分仓」） */
    private data class ParsedRow(
        val barcode: String,
        val productName: String,
        val brandName: String?,
        val branchName: String,
        val availableStock: Int,
        val southReturnStock: Int,
        val eastReturnStock: Int,
        val duplicated: Boolean
    )

    /**
     * 统一扫描入口：逐个 Excel、逐个 sheet 的表头校验 + 行回调。
     * 缺列的 sheet 直接记错并跳过后续行。
     */
    private fun scanFiles(
        files: List<Path>,
        addError: (String) -> Unit,
        onRow: (sheetName: String, header: Map<String, Int>, rowNum: Int, values: Array<String?>) -> Unit
    ) {
        for (path in files) {
            var header: Map<String, Int> = emptyMap()
            var sheetValid = false
            ExcelStreamReader.scan(path, allSheets = true, handler = object : ExcelSheetHandler {
                override fun onHeader(sheetName: String, headerMap: Map<String, Int>) {
                    header = headerMap
                    val missing = requiredHeaders.filter { it !in headerMap }
                    sheetValid = missing.isEmpty()
                    if (!sheetValid) {
                        addError("工作表「$sheetName」缺少必需列：${missing.joinToString("、")}")
                    }
                }

                override fun onRow(sheetName: String, rowNum: Int, values: Array<String?>) {
                    if (!sheetValid) return
                    onRow(sheetName, header, rowNum, values)
                }
            })
        }
    }

    private fun isBlankRow(header: Map<String, Int>, values: Array<String?>): Boolean =
        header.values.none { idx -> !values.getOrNull(idx).isNullOrBlank() }

    private fun parseRow(
        sheetName: String,
        rowNum: Int,
        header: Map<String, Int>,
        values: Array<String?>,
        seenKeys: MutableSet<String>,
        addError: (String) -> Unit
    ): ParsedRow? {
        fun cell(name: String): String? =
            header[name]?.let { idx -> values.getOrNull(idx)?.trim()?.ifEmpty { null } }

        if (isBlankRow(header, values)) return null

        val label = "「$sheetName」第${rowNum + 1}行"
        val barcode = cell("条码")
        val branchName = cell("分仓/门店")
        if (barcode == null) {
            addError("$label：条码为空")
            return null
        }
        if (branchName == null) {
            addError("$label：分仓/门店为空")
            return null
        }

        fun parseIntField(raw: String?, field: String): Int = when {
            raw.isNullOrBlank() || raw == "-" -> 0
            else -> raw.toIntOrNull() ?: raw.toBigDecimalOrNull()?.toInt()
                ?: run {
                    addError("$label：$field 不是整数：$raw")
                    0
                }
        }

        val key = "$barcode\u0000$branchName"
        val duplicated = !seenKeys.add(key)

        return ParsedRow(
            barcode = barcode,
            productName = cell("商品名称") ?: "",
            brandName = cell("品牌名称"),
            branchName = branchName,
            availableStock = parseIntField(cell("剩余可售库存"), "剩余可售库存"),
            southReturnStock = parseIntField(cell("华南客退仓可售"), "华南客退仓可售"),
            eastReturnStock = parseIntField(cell("华东客退仓可售"), "华东客退仓可售"),
            duplicated = duplicated
        )
    }

    /**
     * 解开上传文件为临时目录下的 Excel 路径列表。
     * 按文件内容（魔数）判断类型，不依赖扩展名：
     * - ZIP：若含 xl/workbook.xml 视为单个 xlsx，否则按压缩包解出内部 Excel；
     * - OLE2（D0 CF 11 E0）：老版 .xls；
     * - 其它：明确报「文件为空/上传中断/不是 Excel 或 zip」。
     */
    private fun extractExcelFiles(file: MultipartFile, tempDir: Path): List<Path> {
        val uploaded = tempDir.resolve("upload.bin")
        file.inputStream.use { input -> Files.newOutputStream(uploaded).use { input.copyTo(it) } }
        val size = Files.size(uploaded)
        require(size > 0) { "文件为空（0 字节），可能上传未完成，请重试" }

        val head = ByteArray(8)
        Files.newInputStream(uploaded).use { input -> input.read(head) }
        val isZip = head[0] == 0x50.toByte() && head[1] == 0x4B.toByte()
        val isOle2 = head[0].toInt() == 0xD0 && head[1].toInt() == 0xCF &&
            head[2].toInt() == 0x11 && head[3].toInt() == 0xE0

        if (isOle2) {
            val target = tempDir.resolve("upload.xls")
            Files.move(uploaded, target, StandardCopyOption.REPLACE_EXISTING)
            return listOf(target)
        }
        if (!isZip) {
            throw IllegalArgumentException(
                "文件内容不是 Excel 或 zip（大小 ${size} 字节），请确认上传的是云仓导出的 .zip / .xlsx 文件"
            )
        }
        if (isWorkbookZip(uploaded)) {
            val target = tempDir.resolve("upload.xlsx")
            Files.move(uploaded, target, StandardCopyOption.REPLACE_EXISTING)
            return listOf(target)
        }
        return ZipExcelExtractor.extract(uploaded, tempDir)
    }

    /** zip 内是否包含 xlsx 工作簿（xl/workbook.xml），用于区分「单个 xlsx」与「压缩包」 */
    private fun isWorkbookZip(file: Path): Boolean {
        return runCatching {
            ZipFile(file.toFile()).use { zip ->
                zip.getEntry("xl/workbook.xml") != null || zip.getEntry("xl/workbook.bin") != null
            }
        }.getOrDefault(false)
    }

    private fun deleteRecursively(dir: Path) {
        runCatching {
            if (!Files.exists(dir)) return
            Files.walk(dir).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

    /** 批次号：S + yyyyMMddHHmmss + 3 位随机 */
    private fun newBatchNo(): String {
        val ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
        val rand = ThreadLocalRandom.current().nextInt(0, 1000).toString().padStart(3, '0')
        return "S$ts$rand"
    }
}
