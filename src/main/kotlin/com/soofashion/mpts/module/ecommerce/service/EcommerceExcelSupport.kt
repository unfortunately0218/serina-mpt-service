package com.soofashion.mpts.module.ecommerce.service

import org.apache.poi.ss.usermodel.Cell
import org.apache.poi.ss.usermodel.CellType
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.DateUtil
import org.apache.poi.ss.usermodel.Row
import org.apache.poi.ss.usermodel.Sheet
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId

/**
 * 电商 Excel 解析通用工具。
 */
internal object EcommerceExcelSupport {

    private val datePattern = Regex("""(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})""")

    fun cellText(cell: Cell?, formatter: DataFormatter): String? {
        if (cell == null) return null
        val text = formatter.formatCellValue(cell).trim()
        return text.ifEmpty { null }
    }

    /** 数值单元格：千分位、百分号、"NULL"、"/" 均做兼容，空值返回 null */
    fun decimalValue(cell: Cell?, formatter: DataFormatter): BigDecimal? {
        if (cell == null) return null
        val raw = formatter.formatCellValue(cell).trim()
        if (raw.isEmpty() || raw == "/" || raw.equals("NULL", true) || raw.equals("#N/A", true)) return null
        val cleaned = raw.replace(",", "").removeSuffix("%").trim()
        return cleaned.toBigDecimalOrNull()
    }

    fun dateValue(cell: Cell?, formatter: DataFormatter): LocalDate? {
        if (cell == null) return null
        if (cell.cellType == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
            return cell.localDateTimeCellValue.toLocalDate()
        }
        if (cell.cellType == CellType.NUMERIC && cell.numericCellValue > 20000) {
            return DateUtil.getJavaDate(cell.numericCellValue)
                .toInstant().atZone(ZoneId.systemDefault()).toLocalDate()
        }
        val raw = formatter.formatCellValue(cell).trim()
        if (raw.isEmpty()) return null
        val match = datePattern.find(raw) ?: return null
        val (y, m, d) = match.destructured
        return runCatching { LocalDate.of(y.toInt(), m.toInt(), d.toInt()) }.getOrNull()
    }

    fun isDateCell(cell: Cell?): Boolean {
        if (cell == null) return false
        // DateUtil.isCellDateFormatted 内部会调用 getNumericCellValue，
        // 对「总计/合计」这类字符串单元格会抛 IllegalStateException，必须先判断类型
        val numeric = when (cell.cellType) {
            CellType.NUMERIC -> true
            CellType.FORMULA -> cell.cachedFormulaResultType == CellType.NUMERIC
            else -> false
        }
        if (!numeric) return false
        return DateUtil.isCellDateFormatted(cell) || cell.numericCellValue > 20000
    }

    fun rowIsBlank(row: Row?, formatter: DataFormatter): Boolean {
        if (row == null) return true
        for (idx in 0 until row.lastCellNum.toInt().coerceAtLeast(0)) {
            if (!cellText(row.getCell(idx), formatter).isNullOrBlank()) return false
        }
        return true
    }

    /** 表头行索引：前 [limit] 行中查找包含指定列名的一行，找不到返回 -1 */
    fun findHeaderRow(sheet: Sheet, formatter: DataFormatter, required: String, limit: Int = 10): Int {
        for (r in 0..minOf(limit, sheet.lastRowNum)) {
            val row = sheet.getRow(r) ?: continue
            if (headerNames(row, formatter).contains(required)) return r
        }
        return -1
    }

    fun headerNames(row: Row, formatter: DataFormatter): Map<String, Int> {
        val map = mutableMapOf<String, Int>()
        for (cell in row) {
            val name = cellText(cell, formatter) ?: continue
            // 重复列名（旧月份存在两个「销售件数」）取第一次出现，后续列可能为空列
            map.putIfAbsent(name, cell.columnIndex)
        }
        return map
    }
}
