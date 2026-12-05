package com.soofashion.mpts.module.ecommerce.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.ecommerce.dao.EcommerceShopDailyMapper
import com.soofashion.mpts.module.ecommerce.dto.EcommerceImportResult
import com.soofashion.mpts.module.ecommerce.dto.EcommerceShopDailyTemplateFile
import com.soofashion.mpts.module.ecommerce.entity.EcommerceShopDailyEntity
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
 * 店铺日销导入：以「店铺代号 + 统计日期」为唯一项 upsert。
 * 仅支持店铺编辑中创建的自定义店铺，内置店铺（天猫/拼多多/唯品会）由平台数据管理。
 */
@Service
class EcommerceShopDailyImportService(
    private val dailyMapper: EcommerceShopDailyMapper,
    private val shopService: EcommerceShopService
) {

    companion object {
        private val HEADERS = listOf("店铺代号", "统计日期", "销售量", "销售额", "客户数")
        private val TEMPLATE_NOTES = listOf(
            "店铺代号" to "必填，必须与模板中的自定义店铺代号一致；店铺代号全局唯一，无需填写店铺名称和平台",
            "统计日期" to "必填，格式 yyyy-MM-dd；模板已预置全部自定义店铺行，只填需要导入的行即可",
            "销售量" to "整数，可留空",
            "销售额" to "保留两位小数，可留空；内置店铺（天猫/拼多多/唯品会）请在对应日销页或日报表中维护",
            "客户数" to "整数，可留空"
        )
    }

    private data class ImportItem(
        val shopKey: String,
        val statDate: LocalDate,
        val salesQty: Int?,
        val salesAmount: BigDecimal?,
        val customerCount: Int?
    )

    /** 导入模板：表头 + 全部自定义店铺代号，另附填写说明 */
    fun buildTemplate(): EcommerceShopDailyTemplateFile {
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

            val sheet = workbook.createSheet("店铺日销")
            val header = sheet.createRow(0)
            header.heightInPoints = 24f
            HEADERS.forEachIndexed { index, title ->
                header.createCell(index).apply {
                    setCellValue(title)
                    cellStyle = headStyle
                }
            }
            intArrayOf(16, 14, 12, 16, 12).forEachIndexed { index, width ->
                sheet.setColumnWidth(index, width * 256)
            }
            sheet.createFreezePane(0, 1)

            shopService.customShops().forEachIndexed { index, shop ->
                val row = sheet.createRow(index + 1)
                row.createCell(0).setCellValue(shop.shopCode)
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
            return EcommerceShopDailyTemplateFile("电商店铺日销导入模板.xlsx", out.toByteArray())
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
            val missing = listOf("店铺代号", "统计日期").filter { it !in headerMap }
            if (missing.isNotEmpty()) {
                return EcommerceImportResult.failure("缺少必需列：${missing.joinToString("、")}")
            }

            val codeIdx = headerMap.getValue("店铺代号")
            val dateIdx = headerMap.getValue("统计日期")
            val qtyIdx = headerMap["销售量"]
            val amountIdx = headerMap["销售额"]
            val customerIdx = headerMap["客户数"]

            for (r in headerIdx + 1..sheet.lastRowNum) {
                val row = sheet.getRow(r)
                if (EcommerceExcelSupport.rowIsBlank(row, formatter)) {
                    skipped++
                    continue
                }
                val rowNo = r + 1
                val code = EcommerceExcelSupport.cellText(row.getCell(codeIdx), formatter)
                val statDate = EcommerceExcelSupport.dateValue(row.getCell(dateIdx), formatter)
                val qty = qtyIdx?.let {
                    parseInteger(EcommerceExcelSupport.decimalValue(row.getCell(it), formatter), "销售量", rowNo, errors)
                }
                val amount = amountIdx?.let {
                    parseAmount(EcommerceExcelSupport.decimalValue(row.getCell(it), formatter), "销售额", rowNo, errors)
                }
                val customers = customerIdx?.let {
                    parseInteger(EcommerceExcelSupport.decimalValue(row.getCell(it), formatter), "客户数", rowNo, errors)
                }

                // 模板预置了全部店铺行，未填写日期与数值的行视为空行
                if (statDate == null && qty == null && amount == null && customers == null) {
                    skipped++
                    continue
                }
                // 只填日期、没有任何数值的行也没有导入意义
                if (statDate != null && qty == null && amount == null && customers == null) {
                    skipped++
                    continue
                }
                if (code.isNullOrBlank()) {
                    errors += "第${rowNo}行：店铺代号为空"
                    continue
                }
                if (statDate == null) {
                    errors += "第${rowNo}行：统计日期无法识别"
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
                if (shop.builtin) {
                    errors += "第${rowNo}行：内置店铺（$code）日销由平台数据管理，请在天猫/拼多多日销页维护"
                    continue
                }
                if (!seen.add("${shop.shopKey}|$statDate")) {
                    errors += "第${rowNo}行：店铺 + 日期重复（$code $statDate）"
                    continue
                }
                items += ImportItem(shop.shopKey, statDate, qty, amount, customers)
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

        val dates = items.map { it.statDate }
        val shopKeys = items.map { it.shopKey }.distinct()
        val existing = dailyMapper.selectList(
            QueryWrapper<EcommerceShopDailyEntity>()
                .ge("stat_date", dates.min())
                .le("stat_date", dates.max())
                .`in`("shop_key", shopKeys)
        ).associateBy { "${it.shopKey}|${it.statDate}" }

        var updated = 0
        items.forEach { item ->
            val record = existing["${item.shopKey}|${item.statDate}"]
            if (record == null) {
                dailyMapper.insert(
                    EcommerceShopDailyEntity(
                        shopKey = item.shopKey,
                        statDate = item.statDate,
                        salesQty = item.salesQty,
                        salesAmount = item.salesAmount,
                        customerCount = item.customerCount
                    )
                )
            } else {
                record.salesQty = item.salesQty
                record.salesAmount = item.salesAmount
                record.customerCount = item.customerCount
                dailyMapper.updateById(record)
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

    private fun parseInteger(
        value: BigDecimal?,
        label: String,
        rowNo: Int,
        errors: MutableList<String>
    ): Int? {
        if (value == null) return null
        val intValue = try {
            value.intValueExact()
        } catch (e: ArithmeticException) {
            errors += "第${rowNo}行：${label}必须为整数"
            return null
        }
        if (intValue < 0) {
            errors += "第${rowNo}行：${label}不能为负数"
            return null
        }
        return intValue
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
}
