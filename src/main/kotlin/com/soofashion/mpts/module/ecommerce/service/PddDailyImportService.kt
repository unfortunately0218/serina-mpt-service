package com.soofashion.mpts.module.ecommerce.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.ecommerce.dao.PddDailySalesMapper
import com.soofashion.mpts.module.ecommerce.dto.EcommerceImportResult
import com.soofashion.mpts.module.ecommerce.entity.PddDailySalesEntity
import com.soofashion.mpts.module.ecommerce.entity.PddMetricMapping
import org.apache.poi.ss.usermodel.Cell
import org.apache.poi.ss.usermodel.CellType
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.DateUtil
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId

/**
 * 拼多多日销数据导入：
 * - 跳过「年度」工作表，其余 sheet 名（如 2026年11月）表示数据月份；
 * - A 列为数据日期，年份/月份以 sheet 名称为准；
 * - #DIV/0!、#REF!、#N/A 等错误值记为 0；
 * - 以「数据日期」为唯一项 upsert。
 */
@Service
class PddDailyImportService(
    private val mapper: PddDailySalesMapper
) {

    private val batchSize = 50
    private val monthPattern = Regex("""(\d{4})\s*年\s*(\d{1,2})\s*月""")
    private val hundred = BigDecimal("100")

    @Transactional
    fun importExcel(file: MultipartFile): EcommerceImportResult {
        val formatter = DataFormatter()
        val errors = mutableListOf<String>()
        val entities = mutableListOf<PddDailySalesEntity>()
        val seen = mutableSetOf<LocalDate>()
        var skipped = 0

        WorkbookFactory.create(file.inputStream).use { workbook ->
            for (sheetIdx in 0 until workbook.numberOfSheets) {
                val sheet = workbook.getSheetAt(sheetIdx)
                val title = sheet.sheetName.trim()
                if (title == "年度" || title.contains("年度")) continue
                val monthMatch = monthPattern.find(title) ?: continue
                val year = monthMatch.groupValues[1].toInt()
                val month = monthMatch.groupValues[2].toInt()

                val headerIdx = EcommerceExcelSupport.findHeaderRow(sheet, formatter, "销售额")
                if (headerIdx < 0) continue
                val headerMap = EcommerceExcelSupport.headerNames(sheet.getRow(headerIdx), formatter)

                for (r in headerIdx + 1..sheet.lastRowNum) {
                    val row = sheet.getRow(r) ?: continue
                    if (EcommerceExcelSupport.rowIsBlank(row, formatter)) continue
                    val dateCell = row.getCell(0) ?: break
                    if (!EcommerceExcelSupport.isDateCell(dateCell)) break

                    val rowNo = r + 1
                    val serial = DateUtil.getJavaDate(dateCell.numericCellValue)
                        .toInstant().atZone(ZoneId.systemDefault()).toLocalDate()
                    val statDate = runCatching { LocalDate.of(year, month, serial.dayOfMonth) }
                        .getOrElse { serial.withYear(year) }
                    if (!seen.add(statDate)) {
                        errors += "工作表「$title」第${rowNo}行：数据日期重复（$statDate）"
                        continue
                    }

                    val entity = PddDailySalesEntity(statDate = statDate)
                    PddMetricMapping.setters.forEach { (header, setter) ->
                        val col = headerMap[header] ?: return@forEach
                        val (value, alreadyPercent) = number(row.getCell(col), formatter)
                        val adjusted = if (value != null && !alreadyPercent && header in PddMetricMapping.percentHeaders) {
                            value.multiply(hundred)
                        } else value
                        setter(entity, adjusted)
                    }
                    entities += entity
                }
            }
        }

        if (entities.isEmpty() && errors.isEmpty()) {
            return EcommerceImportResult.failure("Excel 中没有可导入的数据行（已跳过「年度」工作表）")
        }
        if (errors.isNotEmpty()) {
            return EcommerceImportResult(
                success = false,
                message = "导入失败：${errors.size} 行数据有误，未写入",
                totalRows = entities.size,
                skipped = skipped,
                errors = errors.take(100)
            )
        }

        val dates = entities.mapNotNull { it.statDate }
        val existing = if (dates.isEmpty()) emptySet() else mapper.selectList(
            QueryWrapper<PddDailySalesEntity>()
                .select("stat_date")
                .ge("stat_date", dates.min())
                .le("stat_date", dates.max())
        ).mapNotNull { it.statDate }.toSet()

        val updated = entities.count { it.statDate?.let { d -> d in existing } == true }
        val inserted = entities.size - updated

        entities.chunked(batchSize).forEach { mapper.batchUpsert(it) }

        return EcommerceImportResult(
            success = true,
            message = "导入完成：共 ${entities.size} 行，新增 $inserted 行，更新 $updated 行",
            totalRows = entities.size,
            inserted = inserted,
            updated = updated,
            skipped = skipped
        )
    }

    /** 返回数值与「是否已是百分比字符串」；错误单元格一律记 0 */
    private fun number(cell: Cell?, formatter: DataFormatter): Pair<BigDecimal?, Boolean> {
        if (cell == null) return null to false
        return when (cell.cellType) {
            CellType.ERROR -> BigDecimal.ZERO to false
            CellType.NUMERIC -> BigDecimal.valueOf(cell.numericCellValue) to false
            CellType.BLANK -> null to false
            CellType.STRING, CellType.BOOLEAN -> parseText(formatter.formatCellValue(cell))
            CellType.FORMULA -> when (cell.cachedFormulaResultType) {
                CellType.ERROR -> BigDecimal.ZERO to false
                CellType.NUMERIC -> BigDecimal.valueOf(cell.numericCellValue) to false
                else -> parseText(formatter.formatCellValue(cell))
            }
            else -> null to false
        }
    }

    private fun parseText(raw: String): Pair<BigDecimal?, Boolean> {
        val text = raw.trim()
        if (text.isEmpty() || text == "/" || text == "-" || text.equals("NULL", true)) return null to false
        if (text.endsWith("%")) {
            return text.dropLast(1).replace(",", "").trim().toBigDecimalOrNull() to true
        }
        return text.replace(",", "").toBigDecimalOrNull() to false
    }
}
