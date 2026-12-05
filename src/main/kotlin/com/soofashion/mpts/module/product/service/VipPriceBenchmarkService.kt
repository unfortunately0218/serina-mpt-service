package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.product.dao.ProductSkuMapper
import com.soofashion.mpts.module.product.dao.VipPriceBenchmarkMapper
import com.soofashion.mpts.module.product.dto.ProductPriceImportResult
import com.soofashion.mpts.module.product.entity.ProductSkuEntity
import com.soofashion.mpts.module.product.entity.VipPriceBenchmarkEntity
import org.apache.poi.ss.usermodel.Cell
import org.apache.poi.ss.usermodel.CellType
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 唯品会平台对标价导入（平台导出文件，货号维度）
 *
 * 平台文件里的「对标价系数」是上一次活动使用的系数，与本系统价格体系无关，只做记录；
 * 文件本身不带价格等级，导入时由用户选择该文件属于哪个价格等级，整批写入 level。
 */
@Service
class VipPriceBenchmarkService(
    private val benchmarkMapper: VipPriceBenchmarkMapper,
    private val skuMapper: ProductSkuMapper
) {

    private val log = LoggerFactory.getLogger(VipPriceBenchmarkService::class.java)
    private val formatter = DataFormatter()

    companion object {
        private val REQUIRED_HEADERS = listOf("货号", "对标价")
    }

    @Transactional
    fun importExcel(
        file: MultipartFile,
        level: Int,
        operator: String = "system"
    ): ProductPriceImportResult {
        require(level in VipPriceLevels.DAILY..VipPriceLevels.SPECIAL) { "价格等级不合法" }
        val fileName = file.originalFilename.orEmpty()
        val parsed = try {
            parse(file)
        } catch (e: Exception) {
            log.warn("对标价 Excel 解析失败", e)
            return ProductPriceImportResult(success = false, message = "无法解析 Excel 文件：${e.message}")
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
        val osnByMsn = skuMapper.selectList(
            QueryWrapper<ProductSkuEntity>().select("osn", "msn").`in`("msn", msns)
        ).associate { (it.msn ?: "") to (it.osn ?: "") }
        // 一个货号每个价格等级一条对标价，按 (货号, 等级) 覆盖
        val existing = benchmarkMapper.selectList(
            QueryWrapper<VipPriceBenchmarkEntity>().`in`("msn", msns).eq("level", level)
        ).associateBy { it.msn }

        val now = LocalDateTime.now()
        var inserted = 0
        var updated = 0
        parsed.rows.forEach { row ->
            val osn = osnByMsn[row.msn] ?: row.osn
            val entity = existing[row.msn] ?: VipPriceBenchmarkEntity(
                msn = row.msn,
                level = level,
                createTime = now,
                creator = operator
            ).also { inserted++ }

            if (existing[row.msn] != null) updated++
            entity.osn = osn
            entity.level = level
            entity.coefficient = row.coefficient
            entity.benchmarkPrice = row.benchmarkPrice
            entity.histMarketPrice = row.histMarketPrice
            entity.histVipPrice = row.histVipPrice
            entity.histLowPrice = row.histLowPrice
            entity.histLowTime = row.histLowTime
            entity.activityId = row.activityId
            entity.activityName = row.activityName
            entity.activityStartTime = row.activityStartTime
            entity.activityEndTime = row.activityEndTime
            entity.activityType = row.activityType
            entity.sourceFile = fileName
            entity.updateTime = now
            entity.creator = operator

            if (entity.id == null) benchmarkMapper.insert(entity) else benchmarkMapper.updateById(entity)
        }

        return ProductPriceImportResult(
            success = true,
            message = "导入完成（${VipPriceLevels.NAMES[level]}）：新增 $inserted，更新 $updated",
            totalRows = parsed.rows.size,
            inserted = inserted,
            updated = updated
        )
    }

    private data class ParsedRow(
        val msn: String,
        val osn: String,
        val coefficient: BigDecimal?,
        val benchmarkPrice: BigDecimal?,
        val histMarketPrice: BigDecimal?,
        val histVipPrice: BigDecimal?,
        val histLowPrice: BigDecimal?,
        val histLowTime: LocalDateTime?,
        val activityId: String,
        val activityName: String,
        val activityStartTime: LocalDateTime?,
        val activityEndTime: LocalDateTime?,
        val activityType: String
    )

    private data class Parsed(
        val rows: List<ParsedRow>,
        val errors: List<String>
    )

    private fun parse(file: MultipartFile): Parsed {
        val rows = mutableListOf<ParsedRow>()
        val errors = mutableListOf<String>()
        val seen = mutableSetOf<String>()

        file.inputStream.use { input ->
            WorkbookFactory.create(input).use { workbook ->
                val sheet = workbook.getSheetAt(0) ?: return Parsed(emptyList(), listOf("Excel 中没有工作表"))
                val headerRow = sheet.getRow(sheet.firstRowNum)
                    ?: return Parsed(emptyList(), listOf("Excel 缺少表头"))
                val header = mutableMapOf<String, Int>()
                for (i in 0 until headerRow.lastCellNum.toInt()) {
                    val name = cellText(headerRow.getCell(i)).trim()
                    if (name.isNotEmpty()) header[name] = i
                }
                val missing = REQUIRED_HEADERS.filter { it !in header }
                if (missing.isNotEmpty()) {
                    return Parsed(emptyList(), listOf("缺少必需列：${missing.joinToString("、")}（请使用平台导出的对标价文件）"))
                }

                for (rowIndex in sheet.firstRowNum + 1..sheet.lastRowNum) {
                    val row = sheet.getRow(rowIndex) ?: continue
                    val rowNo = rowIndex + 1
                    val msn = cellAt(row, header["货号"]).trim()
                    if (msn.isEmpty()) continue
                    if (!seen.add(msn)) {
                        errors += "第${rowNo}行：货号 $msn 在文件中重复"
                        if (errors.size >= 50) break
                        continue
                    }

                    val coefficient = numOf(cellAt(row, header["对标价系数"]))

                    rows += ParsedRow(
                        msn = msn,
                        osn = cellAt(row, header["款号"]).trim(),
                        coefficient = coefficient,
                        benchmarkPrice = numOf(cellAt(row, header["对标价"])),
                        histMarketPrice = numOf(cellAt(row, header["历史市场价"])),
                        histVipPrice = numOf(cellAt(row, header["历史唯品价"])),
                        histLowPrice = numOf(cellAt(row, header["历史最低价"])),
                        histLowTime = dateTimeAt(row, header["历史最低价时间"]),
                        activityId = cellAt(row, header["单品活动ID"]).trim(),
                        activityName = cellAt(row, header["单品活动名称"]).trim(),
                        activityStartTime = dateTimeAt(row, header["单品活动开始时间"]),
                        activityEndTime = dateTimeAt(row, header["单品活动结束时间"]),
                        activityType = cellAt(row, header["单品活动规划类型"]).trim()
                    )
                    if (errors.size >= 50) break
                }
            }
        }
        return Parsed(rows, errors)
    }

    private fun numOf(text: String): BigDecimal? {
        val normalized = text.replace("￥", "").replace("¥", "").replace(",", "").trim()
        if (normalized.isEmpty() || normalized.equals("None", true)) return null
        return runCatching { BigDecimal(normalized) }.getOrNull()
    }

    /** 时间列优先按 Excel 日期单元格取值，文本再走多格式解析 */
    private fun dateTimeAt(row: org.apache.poi.ss.usermodel.Row, index: Int?): LocalDateTime? {
        if (index == null || index < 0) return null
        val cell = row.getCell(index) ?: return null
        if (cell.cellType == CellType.NUMERIC && org.apache.poi.ss.usermodel.DateUtil.isCellDateFormatted(cell)) {
            return runCatching {
                org.apache.poi.ss.usermodel.DateUtil.getJavaDate(cell.numericCellValue)
                    .toInstant().atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
            }.getOrNull()
        }
        return timeOf(cellText(cell))
    }

    private fun timeOf(text: String): LocalDateTime? {
        val value = text.trim()
        if (value.isEmpty()) return null
        val patterns = listOf(
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd HH:mm",
            "yyyy-MM-dd",
            "yyyy/M/d HH:mm:ss",
            "yyyy/M/d HH:mm",
            "yyyy/M/d",
            "yyyy-MM-dd'T'HH:mm:ss"
        )
        for (p in patterns) {
            runCatching {
                return LocalDateTime.parse(
                    value,
                    java.time.format.DateTimeFormatter.ofPattern(p)
                )
            }
        }
        return null
    }

    private fun cellAt(row: org.apache.poi.ss.usermodel.Row, index: Int?): String {
        if (index == null || index < 0) return ""
        return cellText(row.getCell(index))
    }

    private fun cellText(cell: Cell?): String {
        if (cell == null) return ""
        return when (cell.cellType) {
            CellType.STRING -> cell.stringCellValue
            CellType.NUMERIC -> formatter.formatCellValue(cell)
            CellType.BOOLEAN -> cell.booleanCellValue.toString()
            CellType.FORMULA -> formatter.formatCellValue(cell)
            else -> ""
        }
    }
}
