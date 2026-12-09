package com.soofashion.mpts.module.order.service

import com.soofashion.mpts.common.mq.AsyncImportRunner
import com.soofashion.mpts.common.mq.AsyncImportTypes
import com.soofashion.mpts.module.order.entity.JstOrderEntity
import com.soofashion.mpts.module.product.support.TempFileMultipartFile
import org.apache.poi.openxml4j.opc.OPCPackage
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.xssf.eventusermodel.XSSFReader
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler
import org.apache.poi.xssf.usermodel.XSSFComment
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.web.multipart.MultipartFile
import org.xml.sax.InputSource
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import javax.xml.parsers.SAXParserFactory

/**
 * 聚水潭订单导入。
 *
 * 文件 95MB / 50 万行级别，不能整本 WorkbookFactory 加载，使用 POI 的 SAX 事件流逐行解析。
 * 以「子订单编号」为唯一键增量 upsert，重复导入同一文件只更新，不产生重复行。
 */
@Service
class JstOrderImportService(
    private val jdbcTemplate: JdbcTemplate,
    private val stockoutForecastCache: com.soofashion.mpts.module.inventory.service.StockoutForecastCache
) : AsyncImportRunner {

    private val log = LoggerFactory.getLogger(JstOrderImportService::class.java)

    override fun taskType(): String = AsyncImportTypes.JST_ORDER

    override fun run(files: Map<String, MultipartFile>, operator: String, extra: Map<String, Any?>): Any {
        val file = files["file"] ?: error("请选择聚水潭订单 Excel 文件")
        return importExcel(file)
    }

    fun importExcel(file: MultipartFile): JstOrderImportResult {
        val started = System.currentTimeMillis()
        var totalRows = 0
        var skippedRows = 0
        val errors = mutableListOf<String>()
        var headers: List<String>? = null
        var headerIndex: Map<String, Int> = emptyMap()
        var batch = mutableListOf<JstOrderEntity>()

        val flush: () -> Unit = {
            if (batch.isNotEmpty()) {
                // 整批失败时逐行重试，避免一条脏数据让整份文件导入失败
                skippedRows += upsertBatch(batch, errors)
                batch.clear()
            }
        }

        fun value(values: List<String>, header: String): String {
            val index = headerIndex[header] ?: return ""
            return values.getOrElse(index) { "" }
        }

        val handler = object : XSSFSheetXMLHandler.SheetContentsHandler {
            private var rowValues = arrayOfNulls<String>(32)

            override fun startRow(rowNum: Int) {
                rowValues = arrayOfNulls(32)
            }

            override fun endRow(rowNum: Int) {
                val values = rowValues.map { it?.trim().orEmpty() }
                if (values.all { it.isEmpty() }) return

                if (headers == null) {
                    headers = values.filter { it.isNotEmpty() }
                    headerIndex = values.mapIndexedNotNull { index, name ->
                        name.takeIf { it.isNotEmpty() }?.let { it to index }
                    }.toMap()
                    val missing = REQUIRED_HEADERS.filterNot { headerIndex.containsKey(it) }
                    if (missing.isNotEmpty()) {
                        error("缺少必需列：${missing.joinToString("、")}")
                    }
                    return
                }

                totalRows++
                if (headers!!.size < REQUIRED_HEADERS.size) {
                    error("表头列数不足，至少需要 ${REQUIRED_HEADERS.size} 列")
                }
                val rowNo = rowNum + 1
                runCatching {
                    val subOrderNo = value(values, "子订单编号")
                    require(subOrderNo.isNotBlank()) { "子订单编号为空" }
                    JstOrderEntity(
                        internalOrderNo = value(values, "内部订单号"),
                        onlineOrderNo = value(values, "线上订单号"),
                        shopCode = value(values, "店铺编号"),
                        shopName = value(values, "店铺名称"),
                        shopShortName = value(values, "店铺简称"),
                        orderTime = dateTime(value(values, "下单时间")),
                        buyerAccount = value(values, "买家帐号"),
                        status = value(values, "状态"),
                        platformSite = value(values, "平台站点"),
                        paymentTime = dateTime(value(values, "付款日期")),
                        osn = value(values, "款号"),
                        shipTime = dateTime(value(values, "发货日期")),
                        productCode = value(values, "商品编码"),
                        quantity = value(values, "数量").toIntValue(),
                        unitPrice = value(values, "商品单价").toDecimal(),
                        storeName = value(values, "门店"),
                        productAmount = value(values, "商品金额").toDecimal(),
                        payableAmount = value(values, "应付金额").toDecimal(),
                        paidAmount = value(values, "已付金额").toDecimal(),
                        deductionAmount = value(values, "抵扣金额").toDecimal(),
                        subOrderNo = subOrderNo,
                        nationalCode = value(values, "国标码"),
                        onlineSubOrderNo = value(values, "线上子订单编号"),
                        supplier = value(values, "供应商"),
                        originalOnlineOrderNo = value(values, "原始线上订单号"),
                        brand = value(values, "品牌"),
                        productName = value(values, "商品名称"),
                        colorSpec = value(values, "颜色及规格"),
                        originalPrice = value(values, "原价").toDecimal()
                    )
                }.onSuccess { row ->
                    batch.add(row)
                    if (batch.size >= BATCH_SIZE) flush()
                }.onFailure { e ->
                    skippedRows++
                    if (errors.size < MAX_ERRORS) errors += "第 $rowNo 行：${e.message ?: "数据格式错误"}"
                }
            }

            override fun cell(cellReference: String?, formattedValue: String?, comment: XSSFComment?) {
                if (formattedValue.isNullOrBlank()) return
                val index = columnIndex(cellReference)
                if (index in rowValues.indices) rowValues[index] = formattedValue
            }

            override fun headerFooter(text: String?, isHeader: Boolean, tagName: String?) = Unit
        }

        try {
            // OPCPackage.open(InputStream) 会把每个 zip entry 读进内存来确定大小，
            // 这个 sheet1.xml 解压后约 935MB，会直接撑爆 512MB 数组上限。
            // 落临时文件后用 OPCPackage.open(File) 走 ZipFile 随机读，内存占用才是流式的。
            val tempFile = if (file is TempFileMultipartFile) {
                file.path
            } else {
                val created = Files.createTempFile("jst-order-", ".xlsx")
                file.inputStream.use { input ->
                    Files.newOutputStream(created).use { output -> input.copyTo(output) }
                }
                created
            }
            try {
                OPCPackage.open(tempFile.toFile()).use { pkg ->
                    val reader = XSSFReader(pkg)
                    val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = true }
                    val parser = factory.newSAXParser().xmlReader
                    parser.contentHandler = XSSFSheetXMLHandler(
                        reader.stylesTable,
                        reader.sharedStringsTable,
                        handler,
                        DataFormatter(),
                        false
                    )
                    val sheet = reader.sheetsData.next()
                    sheet.use { parser.parse(InputSource(it)) }
                }
            } finally {
                Files.deleteIfExists(tempFile)
            }
        } catch (e: Exception) {
            log.error("聚水潭订单解析失败", e)
            throw IllegalStateException(e.message ?: "聚水潭订单 Excel 解析失败", e)
        }
        flush()
        // 订单销量是断货预估的输入，导入后立即失效预估缓存，避免刷新后仍是旧数字
        runCatching { stockoutForecastCache.invalidate() }
            .onFailure { log.warn("断货预估缓存失效失败：{}", it.message) }

        val elapsed = System.currentTimeMillis() - started
        log.info(
            "聚水潭订单导入完成：数据行={} 成功={} 跳过={} 耗时={}ms",
            totalRows,
            totalRows - skippedRows,
            skippedRows,
            elapsed
        )
        return JstOrderImportResult(
            success = true,
            message = "导入完成：处理 ${totalRows - skippedRows} 条，跳过 $skippedRows 条，耗时 ${elapsed / 1000} 秒",
            totalRows = totalRows,
            processedRows = totalRows - skippedRows,
            skippedRows = skippedRows,
            errors = errors
        )
    }

    /**
     * 批量写入，整批失败时退化为逐行写入。
     *
     * 返回写入失败的行数，失败明细追加到 errors（如单行数值越界、日期非法）。
     */
    private fun upsertBatch(rows: List<JstOrderEntity>, errors: MutableList<String>): Int {
        if (rows.isEmpty()) return 0
        return try {
            executeBatch(rows)
            0
        } catch (e: DataIntegrityViolationException) {
            log.warn("聚水潭订单批量写入失败，改为逐行写入：{}", rootMessage(e))
            var failed = 0
            rows.forEach { row ->
                runCatching { executeBatch(listOf(row)) }.onFailure { ex ->
                    failed++
                    if (errors.size < MAX_ERRORS) {
                        errors += "子订单 ${row.subOrderNo}：${rootMessage(ex)}"
                    }
                }
            }
            failed
        }
    }

    /**
     * 一条 INSERT 携带多行 VALUES。
     *
     * JDBC 未开 rewriteBatchedStatements 时 batchUpdate 是逐条 execute，
     * 50 万行会变成 50 万次网络往返；这里主动拼多值 SQL，把往返次数降到千级。
     */
    private fun executeBatch(rows: List<JstOrderEntity>) {
        if (rows.isEmpty()) return
        val now = LocalDateTime.now()
        val sql = buildString {
            append("INSERT INTO jst_order (")
            append(UPSERT_COLUMNS)
            append(") VALUES ")
            append(List(rows.size) { ROW_PLACEHOLDER }.joinToString(","))
            append(" ON DUPLICATE KEY UPDATE ")
            append(UPSERT_UPDATE)
        }
        val args = ArrayList<Any?>(rows.size * PLACEHOLDER_COUNT)
        rows.forEach { row ->
            // 聚水潭导出里偶有单元格内容超出列宽（如买家帐号整段备注），按列宽截断，避免整批写入失败
            args.add(clip(row.internalOrderNo, 64))
            args.add(clip(row.onlineOrderNo, 2000))
            args.add(clip(row.shopCode, 64))
            args.add(clip(row.shopName, 128))
            args.add(clip(row.shopShortName, 128))
            args.add(row.orderTime)
            args.add(clip(row.buyerAccount, 128))
            args.add(clip(row.status, 64))
            args.add(clip(row.platformSite, 64))
            args.add(row.paymentTime)
            args.add(clip(row.osn, 64))
            args.add(row.shipTime)
            args.add(clip(row.productCode, 128))
            args.add(row.quantity)
            args.add(row.unitPrice)
            args.add(clip(row.storeName, 128))
            args.add(row.productAmount)
            args.add(row.payableAmount)
            args.add(row.paidAmount)
            args.add(row.deductionAmount)
            args.add(clip(row.subOrderNo, 128))
            args.add(clip(row.nationalCode, 128))
            args.add(clip(row.onlineSubOrderNo, 128))
            args.add(clip(row.supplier, 128))
            args.add(clip(row.originalOnlineOrderNo, 128))
            args.add(clip(row.brand, 128))
            args.add(clip(row.productName, 512))
            args.add(clip(row.colorSpec, 255))
            args.add(row.originalPrice)
            args.add(now)
            args.add(now)
        }
        jdbcTemplate.update(sql, *args.toTypedArray())
    }

    /** 按目标列宽截断字符串，超长部分丢弃 */
    private fun clip(value: String?, max: Int): String? =
        if (value == null || value.length <= max) value else value.substring(0, max)

    /** 取异常链里最贴近数据库的原始信息，避免日志里只剩外层包装 */
    private fun rootMessage(e: Throwable): String {
        var cur: Throwable = e
        while (cur.cause != null && cur.cause !== cur) cur = cur.cause!!
        return cur.message ?: e.message ?: e::class.simpleName.orEmpty()
    }

    fun buildTemplate(): JstOrderTemplateFile {
        XSSFWorkbook().use { workbook ->
            val headFont = workbook.createFont().apply {
                bold = true
                fontHeightInPoints = 10
                color = org.apache.poi.ss.usermodel.IndexedColors.WHITE.index
            }
            val headStyle = workbook.createCellStyle().apply {
                setFont(headFont)
                alignment = org.apache.poi.ss.usermodel.HorizontalAlignment.CENTER
                verticalAlignment = org.apache.poi.ss.usermodel.VerticalAlignment.CENTER
                fillForegroundColor = org.apache.poi.ss.usermodel.IndexedColors.DARK_BLUE.index
                fillPattern = org.apache.poi.ss.usermodel.FillPatternType.SOLID_FOREGROUND
            }
            val sheet = workbook.createSheet("聚水潭订单")
            val header = sheet.createRow(0)
            header.heightInPoints = 26f
            TEMPLATE_HEADERS.forEachIndexed { index, title ->
                header.createCell(index).apply {
                    setCellValue(title)
                    cellStyle = headStyle
                }
            }
            TEMPLATE_WIDTHS.forEachIndexed { index, width ->
                sheet.setColumnWidth(index, width * 256)
            }
            sheet.createFreezePane(0, 1)

            val notes = workbook.createSheet("填写说明")
            notes.createRow(0).apply {
                listOf("项目", "说明").forEachIndexed { index, text ->
                    createCell(index).apply {
                        setCellValue(text)
                        cellStyle = headStyle
                    }
                }
            }
            TEMPLATE_NOTES.forEachIndexed { index, (name, note) ->
                val row = notes.createRow(index + 1)
                row.createCell(0).setCellValue(name)
                row.createCell(1).setCellValue(note)
            }
            notes.setColumnWidth(0, 20 * 256)
            notes.setColumnWidth(1, 90 * 256)

            val out = ByteArrayOutputStream()
            workbook.write(out)
            return JstOrderTemplateFile("聚水潭订单导入模板.xlsx", out.toByteArray())
        }
    }

    private fun columnIndex(reference: String?): Int {
        var index = 0
        for (ch in reference.orEmpty()) {
            if (ch.isLetter()) {
                index = index * 26 + (ch.uppercaseChar() - 'A' + 1)
            } else {
                break
            }
        }
        return index - 1
    }

    private fun String.toDecimal(): BigDecimal? =
        replace(",", "").replace("￥", "").replace("¥", "").trim()
            .takeIf { it.isNotEmpty() }
            ?.toBigDecimalOrNull()

    private fun String.toIntValue(): Int? =
        toDecimal()?.toInt()

    private fun dateTime(value: String): LocalDateTime? {
        if (value.isBlank()) return null
        val text = value.trim()
        for (pattern in DATE_TIME_PATTERNS) {
            runCatching { return LocalDateTime.parse(text, DateTimeFormatter.ofPattern(pattern)) }
        }
        for (pattern in DATE_PATTERNS) {
            runCatching { return LocalDate.parse(text, DateTimeFormatter.ofPattern(pattern)).atStartOfDay() }
        }
        return null
    }

    companion object {
        private const val BATCH_SIZE = 500
        private const val MAX_ERRORS = 50
        private const val PLACEHOLDER_COUNT = 31

        /** 与聚水潭导出顺序一致的完整模板表头（29 维） */
        val TEMPLATE_HEADERS = listOf(
            "内部订单号", "线上订单号", "店铺编号", "店铺名称", "店铺简称", "下单时间",
            "买家帐号", "状态", "应付金额", "平台站点", "付款日期", "已付金额", "抵扣金额",
            "款号", "发货日期", "商品编码", "数量", "商品单价", "门店", "商品金额",
            "子订单编号", "国标码", "线上子订单编号", "供应商", "原始线上订单号", "品牌",
            "商品名称", "颜色及规格", "原价"
        )

        /** 必需列保持历史 26 维，缺金额列的旧文件仍可导入 */
        private val REQUIRED_HEADERS = listOf(
            "内部订单号", "线上订单号", "店铺编号", "店铺名称", "店铺简称", "下单时间",
            "买家帐号", "状态", "平台站点", "付款日期", "款号", "发货日期",
            "商品编码", "数量", "商品单价", "门店", "商品金额", "子订单编号",
            "国标码", "线上子订单编号", "供应商", "原始线上订单号", "品牌",
            "商品名称", "颜色及规格", "原价"
        )
        private val TEMPLATE_WIDTHS = intArrayOf(
            20, 24, 14, 22, 16, 20, 18, 12, 12, 14, 20, 12, 12, 16, 20,
            20, 10, 14, 16, 14, 24, 18, 22, 20, 24, 16, 40, 28, 14
        )
        private val TEMPLATE_NOTES = listOf(
            "行粒度" to "一行代表一个子订单商品行，请保持原始表头与列顺序。",
            "唯一键" to "子订单编号必须填写且唯一；重复导入同一子订单会更新原记录。",
            "日期格式" to "下单时间、付款日期、发货日期建议使用 yyyy-MM-dd HH:mm:ss。",
            "数值格式" to "数量、商品单价、商品金额、应付金额、已付金额、抵扣金额、原价请填写数字，不要带货币符号。"
        )
        private val DATE_TIME_PATTERNS = listOf(
            "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy/MM/dd HH:mm:ss", "yyyy/MM/dd HH:mm",
            "yyyyMMddHHmmss"
        )
        private val DATE_PATTERNS = listOf("yyyy-MM-dd", "yyyy/MM/dd")

        private val ROW_PLACEHOLDER = "(" + List(PLACEHOLDER_COUNT) { "?" }.joinToString(",") + ")"

        private val UPSERT_COLUMNS = """
            internal_order_no, online_order_no, shop_code, shop_name, shop_short_name,
            order_time, buyer_account, status, platform_site, payment_time, osn, ship_time,
            product_code, quantity, unit_price, store_name, product_amount,
            payable_amount, paid_amount, deduction_amount, sub_order_no,
            national_code, online_sub_order_no, supplier, original_online_order_no, brand,
            product_name, color_spec, original_price, create_time, update_time
        """.trimIndent().replace("\n", " ")

        private val UPSERT_UPDATE = """
            internal_order_no = VALUES(internal_order_no),
            online_order_no = VALUES(online_order_no),
            shop_code = VALUES(shop_code),
            shop_name = VALUES(shop_name),
            shop_short_name = VALUES(shop_short_name),
            order_time = VALUES(order_time),
            buyer_account = VALUES(buyer_account),
            status = VALUES(status),
            platform_site = VALUES(platform_site),
            payment_time = VALUES(payment_time),
            osn = VALUES(osn),
            ship_time = VALUES(ship_time),
            product_code = VALUES(product_code),
            quantity = VALUES(quantity),
            unit_price = VALUES(unit_price),
            store_name = VALUES(store_name),
            product_amount = VALUES(product_amount),
            payable_amount = VALUES(payable_amount),
            paid_amount = VALUES(paid_amount),
            deduction_amount = VALUES(deduction_amount),
            national_code = VALUES(national_code),
            online_sub_order_no = VALUES(online_sub_order_no),
            supplier = VALUES(supplier),
            original_online_order_no = VALUES(original_online_order_no),
            brand = VALUES(brand),
            product_name = VALUES(product_name),
            color_spec = VALUES(color_spec),
            original_price = VALUES(original_price),
            update_time = VALUES(update_time)
        """.trimIndent()
    }
}

data class JstOrderImportResult(
    val success: Boolean = true,
    val message: String = "",
    val totalRows: Int = 0,
    val processedRows: Int = 0,
    val skippedRows: Int = 0,
    val errors: List<String> = emptyList()
)

data class JstOrderTemplateFile(
    val fileName: String,
    val content: ByteArray
)
