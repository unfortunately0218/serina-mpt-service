package com.soofashion.mpts.module.ecommerce.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.ecommerce.dao.EcommerceShopYearTargetMapper
import com.soofashion.mpts.module.ecommerce.dto.EcommerceImportResult
import com.soofashion.mpts.module.ecommerce.dto.EcommerceShopTargetRow
import com.soofashion.mpts.module.ecommerce.dto.EcommerceShopYearTargetSaveRequest
import com.soofashion.mpts.module.ecommerce.dto.EcommerceShopYearTargetTemplateFile
import com.soofashion.mpts.module.ecommerce.entity.EcommerceShopYearTargetEntity
import org.apache.poi.ss.usermodel.Cell
import org.apache.poi.ss.usermodel.DataFormatter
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
import java.time.LocalDate

/**
 * 店铺年度目标：内置店铺与自定义店铺统一按年维护销售额目标。
 * 与月度目标相互独立，日报表年度目标直接取本年度的值，不做月度累加。
 */
@Service
class EcommerceShopYearTargetService(
    private val targetMapper: EcommerceShopYearTargetMapper,
    private val shopService: EcommerceShopService
) {

    companion object {
        private val YEAR_PATTERN = Regex("""(\d{4})""")
        private val HEADERS = listOf("店铺代号", "目标年份", "销售额目标")
        private val TEMPLATE_NOTES = listOf(
            "店铺代号" to "必填，必须与模板中的代号一致；店铺代号全局唯一，无需填写店铺名称和平台",
            "目标年份" to "必填，格式 yyyy（如 2026）；模板已按所选年份预置全部店铺行，只填需要导入的行即可",
            "销售额目标" to "单位：元，保留两位小数，可留空"
        )
        private val YEAR_RANGE = 2000..2100
    }

    private data class ImportItem(
        val shopKey: String,
        val year: Int,
        val targetAmount: BigDecimal?
    )

    /** 按年返回全部店铺及已设置的目标 */
    fun list(year: Int): List<EcommerceShopTargetRow> {
        val normalized = normalizeYear(year)
        val targets = targetMapper.selectList(
            QueryWrapper<EcommerceShopYearTargetEntity>().eq("target_year", normalized)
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

    /** 批量保存：销售额目标为空时删除该店铺当年目标 */
    @Transactional
    fun save(request: EcommerceShopYearTargetSaveRequest) {
        val year = normalizeYear(request.year)
        val validKeys = shopService.list().map { it.shopKey }.toSet()
        request.items.forEach { item ->
            val shopKey = item.shopKey.trim()
            require(shopKey in validKeys) { "店铺不存在：$shopKey" }
            require(item.targetAmount == null || item.targetAmount.signum() >= 0) { "销售额目标不能为负数" }
            val existing = targetMapper.selectOne(
                QueryWrapper<EcommerceShopYearTargetEntity>()
                    .eq("shop_key", shopKey)
                    .eq("target_year", year)
            )
            if (item.targetAmount == null) {
                existing?.let { targetMapper.deleteById(it.id) }
                return@forEach
            }
            if (existing == null) {
                targetMapper.insert(
                    EcommerceShopYearTargetEntity(
                        shopKey = shopKey,
                        targetYear = year,
                        targetAmount = item.targetAmount
                    )
                )
            } else {
                existing.targetAmount = item.targetAmount
                targetMapper.updateById(existing)
            }
        }
    }

    /** 导入模板：表头 + 全部店铺代号 + 预置目标年份，另附填写说明 */
    fun buildTemplate(year: Int?): EcommerceShopYearTargetTemplateFile {
        val normalized = normalizeYear(year ?: LocalDate.now().year)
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

            val sheet = workbook.createSheet("店铺年度目标")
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
                row.createCell(1).setCellValue(normalized.toDouble())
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
            return EcommerceShopYearTargetTemplateFile(
                "电商店铺年度目标导入模板.xlsx",
                out.toByteArray()
            )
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
            val missing = listOf("店铺代号", "目标年份").filter { it !in headerMap }
            if (missing.isNotEmpty()) {
                return EcommerceImportResult.failure("缺少必需列：${missing.joinToString("、")}")
            }

            val codeIdx = headerMap.getValue("店铺代号")
            val yearIdx = headerMap.getValue("目标年份")
            val amountIdx = headerMap["销售额目标"]

            for (r in headerIdx + 1..sheet.lastRowNum) {
                val row = sheet.getRow(r)
                if (EcommerceExcelSupport.rowIsBlank(row, formatter)) {
                    skipped++
                    continue
                }
                val rowNo = r + 1
                val code = EcommerceExcelSupport.cellText(row.getCell(codeIdx), formatter)
                val year = yearValue(row.getCell(yearIdx), formatter)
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
                if (year == null) {
                    errors += "第${rowNo}行：目标年份无法识别（应为 yyyy）"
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
                if (!seen.add("${shop.shopKey}|$year")) {
                    errors += "第${rowNo}行：店铺 + 年份重复（$code $year）"
                    continue
                }
                items += ImportItem(shop.shopKey, year, amount)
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

        val years = items.map { it.year }.distinct()
        val shopKeys = items.map { it.shopKey }.distinct()
        val existing = targetMapper.selectList(
            QueryWrapper<EcommerceShopYearTargetEntity>()
                .`in`("target_year", years)
                .`in`("shop_key", shopKeys)
        ).associateBy { "${it.shopKey}|${it.targetYear}" }

        var updated = 0
        items.forEach { item ->
            val record = existing["${item.shopKey}|${item.year}"]
            if (record == null) {
                targetMapper.insert(
                    EcommerceShopYearTargetEntity(
                        shopKey = item.shopKey,
                        targetYear = item.year,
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

    private fun yearValue(cell: Cell?, formatter: DataFormatter): Int? {
        val raw = EcommerceExcelSupport.cellText(cell, formatter) ?: return null
        val match = YEAR_PATTERN.find(raw.replace(",", "")) ?: return null
        return match.groupValues[1].toIntOrNull()?.takeIf { it in YEAR_RANGE }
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

    private fun normalizeYear(value: Int): Int {
        require(value in YEAR_RANGE) { "年份不合法：$value" }
        return value
    }
}