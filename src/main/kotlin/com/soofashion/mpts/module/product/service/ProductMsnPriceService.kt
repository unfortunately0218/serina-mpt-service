package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.soofashion.mpts.module.product.dao.ProductMsnPriceMapper
import com.soofashion.mpts.module.product.dao.ProductSkuMapper
import com.soofashion.mpts.module.product.dto.ProductPriceImportResult
import com.soofashion.mpts.module.product.dto.ProductPriceTemplateFile
import com.soofashion.mpts.module.product.entity.ProductMsnPriceEntity
import com.soofashion.mpts.module.product.entity.ProductSkuEntity
import com.soofashion.mpts.module.product.vo.ProductMsnPriceVO
import org.apache.poi.ss.usermodel.Cell
import org.apache.poi.ss.usermodel.CellType
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.HorizontalAlignment
import org.apache.poi.ss.usermodel.IndexedColors
import org.apache.poi.ss.usermodel.VerticalAlignment
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 商品货号含税成本及唯品会底价（product_msn_price）
 *
 * 以货号为唯一维度（款号、色号由货号自动匹配商品资料，导入无需填写）：
 * - 导入按货号幂等，已存在的货号更新字段，不存在的货号新增；
 * - 唯品会底价可为空；
 * - 单元格留空表示不修改该字段，「清空」或「-」表示把底价置空。
 */
@Service
class ProductMsnPriceService(
    private val mapper: ProductMsnPriceMapper,
    private val productSkuMapper: ProductSkuMapper
) {

    private val log = LoggerFactory.getLogger(ProductMsnPriceService::class.java)
    private val textFormatter = DataFormatter()

    companion object {
        private const val CLEAR_TOKEN = "清空"
        private val MAX_PRICE = BigDecimal("99999999.99")
        private val IMPORT_HEADERS = listOf("货号", "含税成本", "唯品会底价")
        private val TEMPLATE_NOTES = listOf(
            "货号" to "必填，成本与底价的唯一维度（一个货号一行）。款号、色号无需填写，系统按货号自动匹配商品资料。",
            "含税成本" to "含税成本金额（元），最多两位小数。留空表示不修改该货号已有成本。",
            "唯品会底价" to "唯品会底价金额（元），可为空。留空表示不修改；填写「清空」或「-」表示把底价置空。"
        )
    }

    /**
     * 按款号批量取货号成本与底价明细
     */
    fun mapByOsns(osns: Collection<String>): Map<String, List<ProductMsnPriceVO>> {
        val codes = osns.filter { it.isNotBlank() }.distinct()
        if (codes.isEmpty()) return emptyMap()
        return mapper.selectList(
            QueryWrapper<ProductMsnPriceEntity>()
                .`in`("osn", codes)
                .orderByAsc("msn")
        ).groupBy { it.osn }.mapValues { (_, rows) ->
            rows.map {
                ProductMsnPriceVO(
                    msn = it.msn,
                    color = it.color,
                    costPrice = it.costPrice,
                    floorPrice = it.floorPrice
                )
            }
        }
    }

    /**
     * 商品删除时清理该款成本底价记录
     */
    fun deleteByOsns(osns: Collection<String>): Int {
        val codes = osns.filter { it.isNotBlank() }.distinct()
        if (codes.isEmpty()) return 0
        return mapper.delete(QueryWrapper<ProductMsnPriceEntity>().`in`("osn", codes))
    }

    /**
     * 导入成本 / 底价 Excel：首行表头，按货号幂等更新
     */
    @Transactional
    fun importExcel(file: MultipartFile, operator: String = "system"): ProductPriceImportResult {
        val parsed = try {
            parseWorkbook(file)
        } catch (e: Exception) {
            log.warn("商品成本底价 Excel 解析失败", e)
            return ProductPriceImportResult(
                success = false,
                message = "无法解析 Excel 文件：${e.message}"
            )
        }
        if (parsed.errors.isNotEmpty()) {
            return ProductPriceImportResult(
                success = false,
                message = "导入失败，请修正后重试",
                totalRows = parsed.rows.size,
                errors = parsed.errors.take(50)
            )
        }
        if (parsed.rows.isEmpty()) {
            return ProductPriceImportResult(success = false, message = "未读取到有效数据行")
        }

        val msns = parsed.rows.map { it.msn }.distinct()
        val existingMap = mapper.selectList(
            QueryWrapper<ProductMsnPriceEntity>().`in`("msn", msns)
        ).associateBy { it.msn }
        val now = LocalDateTime.now()
        var inserted = 0
        var updated = 0

        parsed.rows.forEach { row ->
            val existing = existingMap[row.msn]
            if (existing == null) {
                mapper.insert(
                    ProductMsnPriceEntity(
                        osn = row.osn,
                        msn = row.msn,
                        color = row.color,
                        costPrice = row.costPrice,
                        floorPrice = row.floorPrice,
                        createTime = now,
                        updateTime = now,
                        creator = operator
                    )
                )
                inserted++
            } else {
                existing.osn = row.osn.ifBlank { existing.osn }
                existing.color = row.color.ifBlank { existing.color }
                if (row.costPrice != null) existing.costPrice = row.costPrice
                if (row.floorTouched) existing.floorPrice = row.floorPrice
                existing.updateTime = now
                existing.creator = operator
                mapper.updateById(existing)
                updated++
            }
            // 货号级导入同步到该货号下所有 SKU，列表与编辑页统一读 SKU 价格
            syncSkuPrices(row)
        }

        return ProductPriceImportResult(
            success = true,
            message = "导入完成：新增 $inserted，更新 $updated",
            totalRows = parsed.rows.size,
            inserted = inserted,
            updated = updated
        )
    }

    /**
     * 导入模板：表头与解析字段一致，另附填写说明 sheet
     */
    fun buildImportTemplate(): ProductPriceTemplateFile {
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

            val sheet = workbook.createSheet("成本底价")
            val header = sheet.createRow(0)
            header.heightInPoints = 24f
            IMPORT_HEADERS.forEachIndexed { index, title ->
                header.createCell(index).apply {
                    setCellValue(title)
                    cellStyle = headStyle
                }
            }
            intArrayOf(26, 14, 16).forEachIndexed { index, width ->
                sheet.setColumnWidth(index, width * 256)
            }
            sheet.createFreezePane(0, 1)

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
            return ProductPriceTemplateFile("商品成本底价导入模板.xlsx", out.toByteArray())
        }
    }

    // ====================== 私有工具 ======================

    /** 解析后的单行 */
    private data class ParsedRow(
        val osn: String,
        val msn: String,
        val color: String,
        val costPrice: BigDecimal?,
        val floorPrice: BigDecimal?,
        /** 该行是否填过底价（含「清空」），未填表示不修改 */
        val floorTouched: Boolean
    )

    private data class ParsedRows(
        val rows: List<ParsedRow>,
        val errors: List<String>
    )

    private fun parseWorkbook(file: MultipartFile): ParsedRows {
        val rows = mutableListOf<ParsedRow>()
        val errors = mutableListOf<String>()
        val seen = mutableSetOf<String>()

        file.inputStream.use { input ->
            WorkbookFactory.create(input).use { workbook ->
                val sheet = workbook.getSheetAt(0)
                    ?: return ParsedRows(emptyList(), listOf("Excel 中没有工作表"))
                val headerRow = sheet.getRow(sheet.firstRowNum)
                    ?: return ParsedRows(emptyList(), listOf("Excel 缺少表头"))
                val header = mutableMapOf<String, Int>()
                for (i in 0 until headerRow.lastCellNum.toInt()) {
                    val name = cellText(headerRow.getCell(i)).trim()
                    if (name.isNotEmpty()) header[name] = i
                }
                val required = listOf("货号", "含税成本", "唯品会底价")
                val missing = required.filter { it !in header }
                if (missing.isNotEmpty()) {
                    return ParsedRows(emptyList(), listOf("缺少必需列：${missing.joinToString("、")}"))
                }

                for (rowIndex in sheet.firstRowNum + 1..sheet.lastRowNum) {
                    val row = sheet.getRow(rowIndex) ?: continue
                    val rowNo = rowIndex + 1

                    val msn = cellAt(row, header["货号"]).trim()
                    val costText = cellAt(row, header["含税成本"]).trim()
                    val floorText = cellAt(row, header["唯品会底价"]).trim()

                    if (msn.isEmpty() && costText.isEmpty() && floorText.isEmpty()) {
                        continue
                    }
                    if (msn.isEmpty()) {
                        errors += "第${rowNo}行：货号不能为空"
                        continue
                    }
                    if (!seen.add(msn)) {
                        errors += "第${rowNo}行：货号 $msn 在文件中重复"
                        continue
                    }
                    if (costText.isEmpty() && floorText.isEmpty()) {
                        errors += "第${rowNo}行：含税成本与唯品会底价至少填写一项"
                        continue
                    }

                    val cost = if (costText.isEmpty()) null else parsePrice(costText)
                    if (costText.isNotEmpty() && cost == null) {
                        errors += "第${rowNo}行：含税成本「$costText」不是有效金额"
                        continue
                    }
                    if (cost != null && cost < BigDecimal.ZERO) {
                        errors += "第${rowNo}行：含税成本不能为负数"
                        continue
                    }

                    val clearFloor = floorText == CLEAR_TOKEN || floorText == "-"
                    val floor = when {
                        clearFloor -> null
                        floorText.isEmpty() -> null
                        else -> parsePrice(floorText)
                    }
                    if (floorText.isNotEmpty() && !clearFloor && floor == null) {
                        errors += "第${rowNo}行：唯品会底价「$floorText」不是有效金额"
                        continue
                    }
                    if (floor != null && floor < BigDecimal.ZERO) {
                        errors += "第${rowNo}行：唯品会底价不能为负数"
                        continue
                    }

                    rows += ParsedRow(
                        osn = "",
                        msn = msn,
                        color = "",
                        costPrice = cost,
                        floorPrice = floor,
                        floorTouched = floorText.isNotEmpty()
                    )
                    if (errors.size >= 50) break
                }
            }
        }

        if (errors.isNotEmpty()) return ParsedRows(rows, errors)

        // 款号 / 色号缺省时按货号从 SKU 带出
        val resolved = fillStyleInfo(rows, errors)
        return ParsedRows(resolved, errors)
    }

    /** 款号 / 色号一律按货号从 product_sku 反查；查不到时按「货号去掉末 3 位色号」兜底推导款号 */
    private fun fillStyleInfo(
        rows: List<ParsedRow>,
        errors: MutableList<String>
    ): List<ParsedRow> {
        if (rows.isEmpty()) return rows
        val msns = rows.map { it.msn }.distinct()
        val skuMap = productSkuMapper.selectList(
            QueryWrapper<ProductSkuEntity>()
                .select("osn", "msn", "color")
                .`in`("msn", msns)
        ).groupBy { it.msn ?: "" }.mapValues { (_, list) -> list.first() }

        return rows.map { row ->
            val sku = skuMap[row.msn]
            val osn = sku?.osn?.takeIf { it.isNotBlank() }
                ?: if (row.msn.length > 3) row.msn.dropLast(3) else ""
            if (osn.isBlank()) {
                errors += "货号 ${row.msn}：未匹配到款号，且货号过短无法推导"
                row
            } else {
                row.copy(osn = osn, color = sku?.color?.takeIf { it.isNotBlank() } ?: "")
            }
        }
    }

    /** 把货号级成本/底价同步到该货号下全部 SKU；未填写的字段不覆盖 */
    private fun syncSkuPrices(row: ParsedRow) {
        val wrapper = UpdateWrapper<ProductSkuEntity>().eq("msn", row.msn)
        var changed = false
        if (row.costPrice != null) {
            wrapper.set("cost_price", row.costPrice)
            changed = true
        }
        if (row.floorTouched) {
            wrapper.set("floor_price", row.floorPrice)
            changed = true
        }
        if (changed) productSkuMapper.update(null, wrapper)
    }

    private fun parsePrice(text: String): BigDecimal? {        val normalized = text.replace("￥", "").replace("¥", "").replace(",", "").trim()
        val value = runCatching { BigDecimal(normalized) }.getOrNull() ?: return null
        if (value > MAX_PRICE) return null
        return value.setScale(2, java.math.RoundingMode.HALF_UP)
    }

    private fun cellAt(row: org.apache.poi.ss.usermodel.Row, index: Int?): String {
        if (index == null || index < 0) return ""
        return cellText(row.getCell(index))
    }

    private fun cellText(cell: Cell?): String {
        if (cell == null) return ""
        return when (cell.cellType) {
            CellType.STRING -> cell.stringCellValue
            CellType.NUMERIC -> textFormatter.formatCellValue(cell)
            CellType.BOOLEAN -> cell.booleanCellValue.toString()
            CellType.FORMULA -> textFormatter.formatCellValue(cell)
            else -> ""
        }
    }
}
