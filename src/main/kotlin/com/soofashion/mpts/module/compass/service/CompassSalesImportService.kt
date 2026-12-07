package com.soofashion.mpts.module.compass.service

import com.soofashion.mpts.module.compass.dao.CompassMsnShelfMapper
import com.soofashion.mpts.module.compass.dao.CompassSkuSalesMapper
import com.soofashion.mpts.module.compass.dto.CompassImportResult
import com.soofashion.mpts.module.compass.entity.CompassMsnShelfEntity
import com.soofashion.mpts.module.compass.entity.CompassSkuSalesEntity
import org.apache.poi.openxml4j.opc.OPCPackage
import org.apache.poi.openxml4j.opc.PackageAccess
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.apache.poi.ss.util.CellReference
import org.apache.poi.util.XMLHelper
import org.apache.poi.xssf.eventusermodel.XSSFReader
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler.SheetContentsHandler
import org.apache.poi.xssf.model.SharedStrings
import org.apache.poi.xssf.model.Styles
import org.apache.poi.xssf.usermodel.XSSFComment
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import org.xml.sax.InputSource
import java.io.File
import java.math.BigDecimal
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ThreadLocalRandom

/**
 * 罗盘「货号粒度销售明细」导入服务（唯品会罗盘导出 Excel）
 *
 * 真实 17 列（无颜色/尺码/条码，均价不入库，由销售额/销售量派生）。
 * 粒度与幂等：(stat_date, product_id) 唯一；跨天不去重，同一商品不同统计日期各保留一行。
 * 同一货号可能对应多个商品ID（重新上架等），因此不能按 (stat_date, msn) 去重，
 * 否则同日两条会互相覆盖丢数据。
 * 重复导入走 INSERT ... ON DUPLICATE KEY UPDATE，不产生重复行。
 *
 * 大文件（单 sheet 可达数百 MB）必须用 XSSFReader + SAX 流式解析，
 * 不能使用 WorkbookFactory 的 DOM 模式，否则 xmlbeans 会把整张表加载进堆导致 OOM。
 */
@Service
class CompassSalesImportService(
    private val compassMapper: CompassSkuSalesMapper,
    private val compassMsnShelfMapper: CompassMsnShelfMapper
) {

    private val log = LoggerFactory.getLogger(CompassSalesImportService::class.java)
    private val dateFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val batchSize = 500

    companion object {
        private val SHELF_TIME_FORMATS = listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm")
    }

    /** 必填列（其余列缺失给默认值/空） */
    private val requiredHeaders = listOf("日期", "商品ID", "商品名称", "货号", "款号", "销售额", "销售量")

    /**
     * 导入 Excel。两遍流式读取：第一遍校验，第二遍分批 upsert。
     * 任一行校验失败则不写入。
     *
     * @param file 已落存储的文件字节包装为 MultipartFile
     * @param importedBy 导入人（SecurityContext 用户名）
     */
    @Transactional
    fun importExcel(file: MultipartFile, importedBy: String): CompassImportResult {
        val batchNo = newBatchNo()
        val tempFile = try {
            copyToTempFile(file)
        } catch (e: Exception) {
            return CompassImportResult.failure(batchNo, listOf("无法读取上传文件：${e.message}"))
        }

        try {
            val xlsx = isZipPackage(tempFile)
            val header = mutableMapOf<String, Int>()
            var headerError: List<String>? = null
            var headerValid = false
            var totalRows = 0
            var skipped = 0
            val errors = ErrorCollector()

            // ===== 第一遍：流式读取 + 校验，不保留行数据 =====
            try {
                scan(
                    file = tempFile,
                    xlsx = xlsx,
                    onHeader = { map ->
                        header.putAll(map)
                        headerError = validateHeader(map)
                        headerValid = headerError == null
                    },
                    onRow = { rowNum, values ->
                        if (headerValid) {
                            if (isBlankRow(values, header)) {
                                skipped++
                            } else {
                                val row = parseRow(values, header, rowNum, errors)
                                if (row != null) totalRows++
                            }
                        }
                    }
                )
            } catch (e: Exception) {
                log.warn("罗盘销售 Excel 解析失败", e)
                return CompassImportResult.failure(batchNo, listOf("无法解析 Excel 文件：${e.message}"))
            }

            headerError?.let { return CompassImportResult.failure(batchNo, it) }
            if (errors.hasErrors) {
                return CompassImportResult(
                    success = false,
                    batchNo = batchNo,
                    message = errors.message(),
                    errors = errors.snapshot()
                )
            }
            if (totalRows == 0) {
                return CompassImportResult.failure(batchNo, listOf("Excel 中没有数据行"))
            }

            // ===== 第二遍：再次流式读取，仅保留一个批次并写入 =====
            var inserted = 0
            var updated = 0
            val pending = ArrayList<CompassSkuSalesEntity>(batchSize)
            val pass2Errors = ErrorCollector()
            val importedAt = LocalDateTime.now()
            // 货号 → 首次上架时间（同货号多商品取最早）
            val shelfTimes = HashMap<String, LocalDateTime>()

            fun flush() {
                if (pending.isEmpty()) return
                val existingByDate = pending.groupBy { it.statDate }.mapValues { (date, group) ->
                    compassMapper.selectExistingProductIds(
                        date,
                        group.map { it.productId }.distinct()
                    ).toHashSet()
                }
                pending.forEach { entity ->
                    if (existingByDate[entity.statDate]?.contains(entity.productId) == true) updated++ else inserted++
                }
                compassMapper.batchUpsert(pending)
                pending.clear()
            }

            scan(
                file = tempFile,
                xlsx = xlsx,
                onHeader = { },
                onRow = { rowNum, values ->
                    if (!isBlankRow(values, header)) {
                        val row = parseRow(values, header, rowNum, pass2Errors)
                            ?: throw IllegalStateException("第${rowNum + 1}行解析失败，已回滚")
                        row.firstShelfTime?.let { time ->
                            val current = shelfTimes[row.msn]
                            if (current == null || time.isBefore(current)) shelfTimes[row.msn] = time
                        }
                        pending += row.toEntity(batchNo, importedAt, importedBy)
                        if (pending.size >= batchSize) flush()
                    }
                }
            )
            flush()
            saveShelfTimes(shelfTimes, batchNo, importedAt)

            return CompassImportResult(
                success = true,
                batchNo = batchNo,
                totalRows = totalRows,
                inserted = inserted,
                updated = updated,
                skipped = skipped,
                message = "导入完成：共 $totalRows 行，新增 $inserted，更新 $updated，跳过空行 $skipped"
            )
        } finally {
            runCatching { Files.deleteIfExists(tempFile.toPath()) }
        }
    }

    /**
     * 首次上架时间按货号落库。
     * 导出表没有该列的老文件不会写入，查询侧对缺失货号回退到最早统计日期。
     */
    private fun saveShelfTimes(times: Map<String, LocalDateTime>, batchNo: String, importedAt: LocalDateTime) {
        if (times.isEmpty()) return
        times.entries
            .map { (msn, time) ->
                CompassMsnShelfEntity(
                    msn = msn,
                    firstShelfTime = time,
                    batchNo = batchNo,
                    updatedAt = importedAt
                )
            }
            .chunked(batchSize)
            .forEach { compassMsnShelfMapper.batchUpsert(it) }
    }

    // 汇总表重建已改为「导入成功后的 MQ 后置任务」（见 CompassImportTaskService.enqueuePostTasks），
    // 导入本身不再触发重建，避免导入请求里夹带分钟级重活。

    // ===================== 解析 =====================

    private fun validateHeader(map: Map<String, Int>): List<String>? {
        if (map.isEmpty()) return listOf("Excel 缺少表头行")
        val missing = requiredHeaders.filter { it !in map }
        return if (missing.isEmpty()) null else listOf("缺少必需列：${missing.joinToString("、")}")
    }

    private fun isBlankRow(values: Array<String?>, header: Map<String, Int>): Boolean =
        requiredHeaders.all { name ->
            val idx = header[name]
            idx == null || values.getOrNull(idx)?.trim().isNullOrEmpty()
        }

    private data class Row(
        val statDate: LocalDate,
        val productId: String,
        val productName: String,
        val msn: String,
        val osn: String,
        val spuId: String?,
        val imageUrl: String?,
        val goodsType: String?,
        val productStatus: String,
        val categoryId: String?,
        val categoryName: String?,
        val brandSn: String?,
        val brandName: String?,
        val detailUv: Int,
        val exposureUv: Int,
        val favoriteCount: Int,
        val cartUv: Int,
        val interestCount: Int,
        val salesAmount: BigDecimal,
        val salesQty: Int,
        val rejectQty: Int,
        val rejectAmount: BigDecimal,
        val customerCount: Int,
        val brandNewCustomerCount: Int,
        val onSaleStock: Int,
        val productLink: String?,
        /** 罗盘导出的「首次上架时间」，按货号汇总后写入 compass_msn_shelf */
        val firstShelfTime: LocalDateTime?
    ) {
        fun toEntity(batchNo: String, importedAt: LocalDateTime, importedBy: String) =
            CompassSkuSalesEntity(
                statDate = statDate,
                productId = productId,
                productName = productName,
                msn = msn,
                osn = osn,
                spuId = spuId,
                imageUrl = imageUrl,
                goodsType = goodsType,
                productStatus = productStatus,
                categoryId = categoryId,
                categoryName = categoryName,
                brandSn = brandSn,
                brandName = brandName,
                detailUv = detailUv,
                exposureUv = exposureUv,
                favoriteCount = favoriteCount,
                cartUv = cartUv,
                salesAmount = salesAmount,
                salesQty = salesQty,
                rejectQty = rejectQty,
                rejectAmount = rejectAmount,
                customerCount = customerCount,
                brandNewCustomerCount = brandNewCustomerCount,
                onSaleStock = onSaleStock,
                productLink = productLink,
                interestCount = interestCount,
                batchNo = batchNo,
                importedAt = importedAt,
                importedBy = importedBy
            )
    }

    private fun parseRow(
        values: Array<String?>,
        header: Map<String, Int>,
        rowNum: Int,
        errors: ErrorCollector
    ): Row? {
        val rowLabel = rowNum + 1

        fun cell(name: String): String? {
            val idx = header[name] ?: return null
            return values.getOrNull(idx)?.trim()?.ifEmpty { null }
        }

        val dateRaw = cell("日期")
        val productId = cell("商品ID")
        val productName = cell("商品名称")
        val msn = cell("货号")
        val osn = cell("款号")
        val amountRaw = cell("销售额")
        val qtyRaw = cell("销售量")

        if (productId == null) errors.add("第${rowLabel}行：商品ID为空")
        if (productName == null) errors.add("第${rowLabel}行：商品名称为空")
        if (msn == null) errors.add("第${rowLabel}行：货号为空")
        if (osn == null) errors.add("第${rowLabel}行：款号为空")
        if (dateRaw == null) errors.add("第${rowLabel}行：日期为空")

        // 日期严格 yyyy-MM-dd
        val statDate: LocalDate? = if (dateRaw != null) {
            runCatching { LocalDate.parse(dateRaw, dateFmt) }
                .getOrElse {
                    errors.add("第${rowLabel}行：日期格式非法（需 yyyy-MM-dd）：$dateRaw")
                    null
                }
        } else null

        // 金额
        val salesAmount: BigDecimal? = amountRaw?.toBigDecimalOrNull()
            ?: run {
                errors.add("第${rowLabel}行：销售额不是数字：$amountRaw")
                null
            }

        // 整数计数（兼容 Excel 数值格带出的 "193.0"）
        fun parseInt(raw: String?, name: String): Int? = when {
            raw.isNullOrBlank() -> 0
            else -> raw.toIntOrNull() ?: raw.toBigDecimalOrNull()?.toInt()
                ?: run {
                    errors.add("第${rowLabel}行：$name 不是整数：$raw")
                    null
                }
        }

        val salesQty = parseInt(qtyRaw, "销售量")
        // 老版导出无拒退列，缺失按 0；列名兼容「拒退数量/拒退件数」「拒退金额/拒退商品金额」
        val rejectQtyRaw = cell("拒退数量") ?: cell("拒退件数")
        val rejectAmountRaw = cell("拒退金额") ?: cell("拒退商品金额")
        val rejectQty = parseInt(rejectQtyRaw, "拒退数量")
        val rejectAmount: BigDecimal? = if (rejectAmountRaw == null) {
            BigDecimal.ZERO
        } else {
            rejectAmountRaw.toBigDecimalOrNull() ?: run {
                errors.add("第${rowLabel}行：拒退金额不是数字：$rejectAmountRaw")
                null
            }
        }
        val detailUv = parseInt(cell("商详UV"), "商详UV")
        val exposureUv = parseInt(cell("曝光UV"), "曝光UV")
        val favoriteCount = parseInt(cell("收藏人数"), "收藏人数")
        val cartUv = parseInt(
            cell("加购UV(加购用户数)") ?: cell("加购UV（加购用户数）") ?: cell("加购UV"),
            "加购UV"
        )
        val interestCount = parseInt(cell("兴趣人数"), "兴趣人数")
        val customerCount = parseInt(cell("客户数"), "客户数")
        val brandNewCustomerCount = parseInt(cell("品牌新客数"), "品牌新客数")
        val onSaleStock = parseInt(cell("在售库存"), "在售库存")

        // 关键必填解析失败则跳过本行（错误已记录）
        if (statDate == null || salesAmount == null || salesQty == null ||
            rejectQty == null || rejectAmount == null ||
            productId == null || productName == null || msn == null || osn == null
        ) {
            return null
        }

        return Row(
            statDate = statDate,
            productId = productId,
            productName = productName,
            msn = msn,
            osn = osn,
            spuId = cell("P_SPU_ID"),
            imageUrl = cell("商品图片"),
            goodsType = cell("货品类型"),
            productStatus = cell("商品状态")?.take(32) ?: "上架",
            categoryId = cell("三级分类Id") ?: cell("三级分类ID"),
            categoryName = cell("三级分类名称"),
            brandSn = cell("品牌SN"),
            brandName = cell("品牌名称"),
            detailUv = detailUv ?: 0,
            exposureUv = exposureUv ?: 0,
            favoriteCount = favoriteCount ?: 0,
            cartUv = cartUv ?: 0,
            interestCount = interestCount ?: 0,
            salesAmount = salesAmount,
            salesQty = salesQty,
            rejectQty = rejectQty,
            rejectAmount = rejectAmount,
            customerCount = customerCount ?: 0,
            brandNewCustomerCount = brandNewCustomerCount ?: 0,
            onSaleStock = onSaleStock ?: 0,
            productLink = cell("商品链接"),
            firstShelfTime = parseShelfTime(cell("首次上架时间"))
        )
    }

    /** 首次上架时间：兼容 "yyyy-MM-dd HH:mm:ss" / "yyyy-MM-dd HH:mm" / "yyyy-MM-dd"，缺失或非法返回 null */
    private fun parseShelfTime(raw: String?): LocalDateTime? {
        if (raw.isNullOrBlank()) return null
        val text = raw.trim()
        for (pattern in SHELF_TIME_FORMATS) {
            runCatching { return LocalDateTime.parse(text, DateTimeFormatter.ofPattern(pattern)) }
        }
        runCatching { return LocalDate.parse(text, dateFmt).atStartOfDay() }
        return null
    }

    private class ErrorCollector {
        var count = 0
            private set

        private val items = ArrayList<String>()
        private var truncated = false

        val hasErrors: Boolean get() = count > 0

        fun add(message: String) {
            count++
            if (items.size < MAX_ERRORS) items += message else truncated = true
        }

        fun snapshot(): List<String> = items.toList()

        fun message(): String =
            if (truncated) "校验未通过，共 $count 处错误（仅展示前 ${items.size} 条），未写入"
            else "校验未通过，共 $count 处错误，未写入"

        companion object {
            private const val MAX_ERRORS = 200
        }
    }

    // ===================== 流式读取 =====================

    private fun scan(
        file: File,
        xlsx: Boolean,
        onHeader: (Map<String, Int>) -> Unit,
        onRow: (Int, Array<String?>) -> Unit
    ) {
        if (xlsx) scanXlsx(file, onHeader, onRow) else scanWorkbook(file, onHeader, onRow)
    }

    /**
     * .xlsx 走事件模型：解压后逐行 SAX 解析，内存占用与行数无关。
     * OPCPackage 必须从 File 打开（随机访问），InputStream 方式会把整包解压进内存。
     */
    private fun scanXlsx(
        file: File,
        onHeader: (Map<String, Int>) -> Unit,
        onRow: (Int, Array<String?>) -> Unit
    ) {
        OPCPackage.open(file, PackageAccess.READ).use { pkg ->
            val reader = XSSFReader(pkg)
            reader.setUseReadOnlySharedStringsTable(true)
            val styles: Styles? = reader.stylesTable
            val strings: SharedStrings? = reader.sharedStringsTable
            val sheets = reader.sheetsData
            if (!sheets.hasNext()) throw IllegalArgumentException("Excel 中没有工作表")
            sheets.next().use { input ->
                val parser = XMLHelper.newXMLReader()
                parser.contentHandler = XSSFSheetXMLHandler(
                    styles,
                    strings,
                    StreamingRowHandler(onHeader, onRow),
                    DataFormatter(),
                    false
                )
                parser.parse(InputSource(input))
            }
        }
    }

    /** .xls（BIFF，最多 6.5 万行）回退到传统读取 */
    private fun scanWorkbook(
        file: File,
        onHeader: (Map<String, Int>) -> Unit,
        onRow: (Int, Array<String?>) -> Unit
    ) {
        WorkbookFactory.create(file).use { workbook ->
            if (workbook.numberOfSheets == 0) throw IllegalArgumentException("Excel 中没有工作表")
            val sheet = workbook.getSheetAt(0)
            val formatter = DataFormatter()
            val header = LinkedHashMap<String, Int>()
            val headerRow = sheet.getRow(0)
            if (headerRow != null) {
                for (cell in headerRow) {
                    val name = formatter.formatCellValue(cell).trim()
                    if (name.isNotEmpty()) header[name] = cell.columnIndex
                }
            }
            onHeader(header)
            val width = (header.values.maxOrNull() ?: -1) + 1
            if (width <= 0) return
            for (i in 1..sheet.lastRowNum) {
                val row = sheet.getRow(i) ?: continue
                val values = arrayOfNulls<String>(width)
                for (cell in row) {
                    if (cell.columnIndex in 0 until width) {
                        values[cell.columnIndex] = formatter.formatCellValue(cell)
                    }
                }
                onRow(i, values)
            }
        }
    }

    private class StreamingRowHandler(
        private val onHeader: (Map<String, Int>) -> Unit,
        private val onRow: (Int, Array<String?>) -> Unit
    ) : SheetContentsHandler {

        private var headerWidth = 0
        private var headerDone = false
        private var cells = HashMap<Int, String>()
        private var nextColumn = 0

        override fun startRow(rowNum: Int) {
            cells = HashMap()
            nextColumn = 0
        }

        override fun endRow(rowNum: Int) {
            if (!headerDone) {
                val header = LinkedHashMap<String, Int>()
                cells.forEach { (column, value) ->
                    val name = value.trim()
                    if (name.isNotEmpty()) header[name] = column
                }
                headerWidth = (header.values.maxOrNull() ?: -1) + 1
                headerDone = true
                onHeader(header)
                return
            }
            val values = arrayOfNulls<String>(headerWidth)
            cells.forEach { (column, value) ->
                if (column in 0 until headerWidth) values[column] = value
            }
            onRow(rowNum, values)
        }

        override fun cell(cellReference: String?, formattedValue: String?, comment: XSSFComment?) {
            val column = if (cellReference != null) CellReference(cellReference).col.toInt() else nextColumn
            nextColumn = column + 1
            if (column >= 0) cells[column] = formattedValue ?: ""
        }
    }

    // ===================== 文件工具 =====================

    private fun copyToTempFile(file: MultipartFile): File {
        // 已是落盘文件（任务队列通道下传）就直接复用，省掉一次整文件复制
        if (file is com.soofashion.mpts.module.product.support.TempFileMultipartFile) {
            return file.path.toFile()
        }
        val temp = Files.createTempFile("mpts-compass-", ".tmp").toFile()
        try {
            file.inputStream.use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            }
            return temp
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
    }

    private fun isZipPackage(file: File): Boolean {
        val magic = ByteArray(2)
        val read = file.inputStream().use { it.read(magic) }
        return read == 2 && magic[0] == 0x50.toByte() && magic[1] == 0x4B.toByte()
    }

    /** 批次号：C + yyyyMMddHHmmss + 3 位随机 */
    private fun newBatchNo(): String {
        val ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
        val rand = ThreadLocalRandom.current().nextInt(0, 1000).toString().padStart(3, '0')
        return "C$ts$rand"
    }
}
