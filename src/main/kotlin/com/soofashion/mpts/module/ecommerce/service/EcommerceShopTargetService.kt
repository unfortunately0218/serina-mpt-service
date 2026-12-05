package com.soofashion.mpts.module.ecommerce.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.ecommerce.dao.EcommerceShopTargetMapper
import com.soofashion.mpts.module.ecommerce.dto.EcommerceImportResult
import com.soofashion.mpts.module.ecommerce.dto.EcommerceShopTargetRow
import com.soofashion.mpts.module.ecommerce.dto.EcommerceShopTargetQuickSaveRequest
import com.soofashion.mpts.module.ecommerce.dto.EcommerceShopTargetSaveRequest
import com.soofashion.mpts.module.ecommerce.dto.EcommerceShopTargetTemplateFile
import com.soofashion.mpts.module.ecommerce.entity.EcommerceShopTargetEntity
import org.apache.poi.ss.usermodel.Cell
import org.apache.poi.ss.usermodel.CellType
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.DateUtil
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.HorizontalAlignment
import org.apache.poi.ss.usermodel.IndexedColors
import org.apache.poi.ss.usermodel.VerticalAlignment
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/**
 * 店铺月度目标：内置店铺与自定义店铺统一按月维护销售额目标。
 * 导入以「店铺代号 + 目标月份」为唯一项 upsert，代号全局唯一即可定位店铺。
 */
@Service
class EcommerceShopTargetService(
    private val targetMapper: EcommerceShopTargetMapper,
    private val shopService: EcommerceShopService
) {

    companion object {
        private val MONTH_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM")
        private val MONTH_PATTERN = Regex("""(\d{4})[-/.年](\d{1,2})""")
        private val HEADERS = listOf("店铺代号", "目标月份", "销售额目标")
        private val TEMPLATE_NOTES = listOf(
            "店铺代号" to "必填，必须与模板中的代号一致；店铺代号全局唯一，无需填写店铺名称和平台",
            "目标月份" to "必填，格式 yyyy-MM；模板已按所选月份预置全部店铺行，只填需要导入的行即可",
            "销售额目标" to "单位：元，保留两位小数，可留空"
        )
    }

    private data class ImportItem(
        val shopKey: String,
        val month: String,
        val targetAmount: BigDecimal?
    )

    /** 按月返回全部店铺及已设置的目标 */
    fun list(month: String): List<EcommerceShopTargetRow> {
        val normalized = normalizeMonth(month)
        val targets = targetMapper.selectList(
            QueryWrapper<EcommerceShopTargetEntity>().eq("target_month", normalized)
        ).associateBy { it.shopKey }
        return shopService.list().map { shop ->
            val target = targets[shop.shopKey]
            EcommerceShopTargetRow(
                shopKey = shop.shopKey,
                platform = shop.platform,
                shopName = shop.shopName,
                shopCode = shop.shopCode,
                builtin = shop.builtin,
                targetId = target?.id,
                targetAmount = target?.targetAmount
            )
        }
    }

    /** 批量保存：销售额目标为空时删除该店铺当月目标 */
    @Transactional
    fun save(request: EcommerceShopTargetSaveRequest) {
        val month = normalizeMonth(request.month)
        val validKeys = shopService.list().map { it.shopKey }.toSet()
        request.items.forEach { item ->
            val shopKey = item.shopKey.trim()
            require(shopKey in validKeys) { "店铺不存在：$shopKey" }
            require(item.targetAmount == null || item.targetAmount.signum() >= 0) { "销售额目标不能为负数" }
            val existing = targetMapper.selectOne(
                QueryWrapper<EcommerceShopTargetEntity>()
                    .eq("shop_key", shopKey)
                    .eq("target_month", month)
            )
            if (item.targetAmount == null) {
                existing?.let { targetMapper.deleteById(it.id) }
                return@forEach
            }
            if (existing == null) {
                targetMapper.insert(
                    EcommerceShopTargetEntity(
                        shopKey = shopKey,
                        targetMonth = month,
                        targetAmount = item.targetAmount
                    )
                )
            } else {
                existing.targetAmount = item.targetAmount
                targetMapper.updateById(existing)
            }
        }
    }

    /** 日报表快捷编辑：按店铺 + 月份 upsert 销售额目标，保留已有销售量目标 */
    @Transactional
    fun quickSave(request: EcommerceShopTargetQuickSaveRequest) {
        val shopKey = shopService.requireShop(request.shopKey).shopKey
        val month = normalizeMonth(request.month)
        val amount = request.targetAmount
        require(amount == null || amount.signum() >= 0) { "销售额目标不能为负数" }
        val existing = targetMapper.selectOne(
            QueryWrapper<EcommerceShopTargetEntity>()
                .eq("shop_key", shopKey)
                .eq("target_month", month)
        )
        if (existing == null) {
            if (amount == null) return
            targetMapper.insert(
                EcommerceShopTargetEntity(
                    shopKey = shopKey,
                    targetMonth = month,
                    targetAmount = amount
                )
            )
            return
        }
        existing.targetAmount = amount
        if (existing.targetAmount == null && existing.targetQty == null) {
            targetMapper.deleteById(existing.id)
        } else {
            targetMapper.updateById(existing)
        }
    }

    /** 导入模板：表头 + 全部店铺代号 + 预置目标月份，另附填写说明 */
    fun buildTemplate(month: String?): EcommerceShopTargetTemplateFile {
        val normalized = normalizeMonth(month?.takeIf { it.isNotBlank() } ?: YearMonth.now().format(MONTH_FORMAT))
        XSSFWorkbook().use { workbook ->
            val headFont = workbook.createFont().apply {
                bold = true
                fontHeightInPoints = 10
                color = IndexedColors.WHITE.index
            }
            val headStyle = workbook.createCellStyle().apply {
                setFont(headFont)
                alignment = HorizontalAlignment.CENTER
                verticalAlignment = VerticalAlignment.CENTER
                fillForegroundColor = IndexedColors.DARK_BLUE.index
                fillPattern = FillPatternType.SOLID_FOREGROUND
            }

            val sheet = workbook.createSheet("店铺月度目标")
            val header = sheet.createRow(0)
            header.heightInPoints = 24f
            HEADERS.forEachIndexed { index, title ->
                header.createCell(index).apply {
                    setCellValue(title)
                    cellStyle = headStyle
                }
            }
            intArrayOf(16, 14, 18).forEachIndexed { index, width ->
                sheet.setColumnWidth(index, width * 256)
            }
            sheet.createFreezePane(0, 1)

            shopService.list().forEachIndexed { index, shop ->
                val row = sheet.createRow(index + 1)
                row.createCell(0).setCellValue(shop.shopCode)
                row.createCell(1).setCellValue(normalized)
            }

            val notes = workbook.createSheet("填写说明")
            notes.createRow(0).apply {
                createCell(0).apply {
                    setCellValue("列名")
                    cellStyle = headStyle
                }
                createCell(1).apply {
                    setCellValue("填写说明")
                    cellStyle = headStyle
                }
            }
            TEMPLATE_NOTES.forEachIndexed { index, (name, note) ->
                val row = notes.createRow(index + 1)
                row.createCell(0).setCellValue(name)
                row.createCell(1).setCellValue(note)
            }
            notes.setColumnWidth(0, 16 * 256)
            notes.setColumnWidth(1, 80 * 256)

            val out = ByteArrayOutputStream()
            workbook.write(out)
            return EcommerceShopTargetTemplateFile("电商店铺月度目标导入模板.xlsx", out.toByteArray())
        }
    }

    @Transactional
    fun importExcel(file: MultipartFile): EcommerceImportResult {
        val formatter = DataFormatter()
        val errors = mutableListOf<String>()
        val items = mutableListOf<ImportItem>()
        val seen = mutableSetOf<String>()
        var skipped = 0

        val byCode = shopService.list().groupBy { it.shopCode }

        WorkbookFactory.create(file.inputStream).use { workbook ->
            val sheet = (0 until workbook.numberOfSheets)
                .map { workbook.getSheetAt(it) }
                .firstOrNull { EcommerceExcelSupport.findHeaderRow(it, formatter, "店铺代号") >= 0 }
                ?: return EcommerceImportResult.failure("未找到包含「店铺代号」的工作表")

            val headerIdx = EcommerceExcelSupport.findHeaderRow(sheet, formatter, "店铺代号")
            val headerMap = EcommerceExcelSupport.headerNames(sheet.getRow(headerIdx), formatter)
            val missing = listOf("店铺代号", "目标月份").filter { it !in headerMap }
            if (missing.isNotEmpty()) {
                return EcommerceImportResult.failure("缺少必需列：${missing.joinToString("、")}")
            }

            val codeIdx = headerMap.getValue("店铺代号")
            val monthIdx = headerMap.getValue("目标月份")
            val amountIdx = headerMap["销售额目标"]

            for (r in headerIdx + 1..sheet.lastRowNum) {
                val row = sheet.getRow(r)
                if (EcommerceExcelSupport.rowIsBlank(row, formatter)) {
                    skipped++
                    continue
                }
                val rowNo = r + 1
                val code = EcommerceExcelSupport.cellText(row.getCell(codeIdx), formatter)
                val month = monthValue(row.getCell(monthIdx), formatter)
                val amount = amountIdx?.let {
                    parseAmount(EcommerceExcelSupport.decimalValue(row.getCell(it), formatter), "销售额目标", rowNo, errors)
                }

                // 模板预置了全部店铺行，未填写销售额目标的行视为空行
                if (amount == null) {
                    skipped++
                    continue
                }
                if (code.isNullOrBlank()) {
                    errors += "第${rowNo}行：店铺代号为空"
                    continue
                }
                if (month == null) {
                    errors += "第${rowNo}行：目标月份无法识别（应为 yyyy-MM）"
                    continue
                }
                val candidates = byCode[code].orEmpty()
                val shop = candidates.singleOrNull()
                if (shop == null) {
                    errors += if (candidates.isEmpty()) {
                        "第${rowNo}行：店铺代号不存在（$code）"
                    } else {
                        "第${rowNo}行：店铺代号「$code」存在重复，请联系管理员处理"
                    }
                    continue
                }
                if (!seen.add("${shop.shopKey}|$month")) {
                    errors += "第${rowNo}行：店铺 + 月份重复（$code $month）"
                    continue
                }
                items += ImportItem(shop.shopKey, month, amount)
            }
        }

        if (items.isEmpty() && errors.isEmpty()) {
            return EcommerceImportResult.failure("Excel 中没有可导入的数据行")
        }
        if (errors.isNotEmpty()) {
            return EcommerceImportResult(
                success = false,
                message = "导入失败：${errors.size} 行数据有误，未写入",
                totalRows = items.size,
                skipped = skipped,
                errors = errors.take(100)
            )
        }

        val months = items.map { it.month }.distinct()
        val shopKeys = items.map { it.shopKey }.distinct()
        val existing = targetMapper.selectList(
            QueryWrapper<EcommerceShopTargetEntity>()
                .`in`("target_month", months)
                .`in`("shop_key", shopKeys)
        ).associateBy { "${it.shopKey}|${it.targetMonth}" }

        var updated = 0
        items.forEach { item ->
            val record = existing["${item.shopKey}|${item.month}"]
            if (record == null) {
                targetMapper.insert(
                    EcommerceShopTargetEntity(
                        shopKey = item.shopKey,
                        targetMonth = item.month,
                        targetAmount = item.targetAmount
                    )
                )
            } else {
                record.targetAmount = item.targetAmount
                targetMapper.updateById(record)
                updated++
            }
        }

        return EcommerceImportResult(
            success = true,
            message = "导入完成：共 ${items.size} 行，新增 ${items.size - updated} 行，更新 $updated 行，跳过空行 $skipped",
            totalRows = items.size,
            inserted = items.size - updated,
            updated = updated,
            skipped = skipped
        )
    }

    private fun monthValue(cell: Cell?, formatter: DataFormatter): String? {
        if (cell == null) return null
        if (cell.cellType == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
            return YearMonth.from(cell.localDateTimeCellValue.toLocalDate()).format(MONTH_FORMAT)
        }
        val raw = formatter.formatCellValue(cell).trim()
        if (raw.isEmpty()) return null
        val match = MONTH_PATTERN.find(raw) ?: return null
        val (year, month) = match.destructured
        return runCatching { YearMonth.of(year.toInt(), month.toInt()).format(MONTH_FORMAT) }.getOrNull()
    }

    private fun parseAmount(
        value: BigDecimal?,
        label: String,
        rowNo: Int,
        errors: MutableList<String>
    ): BigDecimal? {
        if (value == null) return null
        if (value.signum() < 0) {
            errors += "第${rowNo}行：${label}不能为负数"
            return null
        }
        return value
    }

    private fun normalizeMonth(value: String): String {
        val text = value.trim()
        require(text.isNotEmpty()) { "目标月份不能为空" }
        return runCatching { YearMonth.parse(text, MONTH_FORMAT).format(MONTH_FORMAT) }
            .getOrElse { throw IllegalArgumentException("目标月份格式应为 yyyy-MM") }
    }
}
