package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.product.dao.ProductMapper
import com.soofashion.mpts.module.product.dto.ImportResult
import com.soofashion.mpts.module.product.dto.ProductPriceTemplateFile
import com.soofashion.mpts.module.product.entity.ProductEntity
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

/**
 * 商品供应商信息导入（款号、供应商、供应商编码）。
 *
 * 只更新已有商品的供应商与供应商编码，不新增商品，不改动商品其他字段。
 * 文件里只填其中一列时，另一列保留原值；两列都为空的行会跳过并给出提示。
 */
@Service
class ProductSupplierImportService(
    private val productMapper: ProductMapper
) {

    /** 供应商信息导入模板：款号、供应商、供应商编码。 */
    fun buildTemplate(): ProductPriceTemplateFile {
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

            val sheet = workbook.createSheet("供应商信息")
            val header = sheet.createRow(0)
            header.heightInPoints = 24f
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
                createCell(0).apply {
                    setCellValue("列名")
                    cellStyle = headStyle
                }
                createCell(1).apply {
                    setCellValue("是否必填")
                    cellStyle = headStyle
                }
                createCell(2).apply {
                    setCellValue("填写说明")
                    cellStyle = headStyle
                }
            }
            TEMPLATE_NOTES.forEachIndexed { index, (name, required, note) ->
                val row = notes.createRow(index + 1)
                row.createCell(0).setCellValue(name)
                row.createCell(1).setCellValue(required)
                row.createCell(2).setCellValue(note)
            }
            notes.setColumnWidth(0, 18 * 256)
            notes.setColumnWidth(1, 12 * 256)
            notes.setColumnWidth(2, 70 * 256)

            val out = ByteArrayOutputStream()
            workbook.write(out)
            return ProductPriceTemplateFile("商品供应商信息导入模板.xlsx", out.toByteArray())
        }
    }

    @Transactional
    fun importExcel(file: MultipartFile): ImportResult {
        val errors = mutableListOf<String>()
        val workbook = try {
            WorkbookFactory.create(file.inputStream)
        } catch (e: Exception) {
            throw IllegalArgumentException("无法解析 Excel 文件：${e.message}")
        }

        try {
            val sheet = workbook.getSheetAt(0)
            val headerRow = sheet.getRow(0)
                ?: return ImportResult.failure("Excel 缺少表头")
            val formatter = DataFormatter()
            val headerMap = mutableMapOf<String, Int>()
            for ((idx, cell) in headerRow.iterator().withIndex()) {
                val name = formatter.formatCellValue(cell).trim()
                if (name.isNotBlank()) headerMap[name] = idx
            }

            val osnCol = headerMap["款号"]
            val supplierCol = headerMap["供应商"] ?: headerMap["供应商名称"]
            val supplierCodeCol = headerMap["供应商编码"]
            val missing = mutableListOf<String>()
            if (osnCol == null) missing += "款号"
            if (supplierCol == null) missing += "供应商"
            if (supplierCodeCol == null) missing += "供应商编码"
            if (missing.isNotEmpty()) {
                return ImportResult.failure("缺少必需列：${missing.joinToString("、")}")
            }

            data class SupplierRow(
                var supplier: String?,
                var supplierCode: String?
            )

            val rows = linkedMapOf<String, SupplierRow>()
            for (i in 1..sheet.lastRowNum) {
                val row = sheet.getRow(i) ?: continue
                val rowNum = i + 1
                fun cell(idx: Int?): String? =
                    if (idx != null) formatter.formatCellValue(row.getCell(idx)).trim().ifEmpty { null } else null

                val osn = cell(osnCol)
                val supplier = cell(supplierCol)
                val supplierCode = cell(supplierCodeCol)

                if (osn == null && supplier == null && supplierCode == null) continue
                if (osn == null) {
                    errors += "第${rowNum}行：款号为空"
                    continue
                }
                if (supplier == null && supplierCode == null) {
                    errors += "第${rowNum}行：供应商和供应商编码不能同时为空"
                    continue
                }

                val existing = rows[osn]
                if (existing == null) {
                    rows[osn] = SupplierRow(supplier, supplierCode)
                } else {
                    if (supplier != null) existing.supplier = supplier
                    if (supplierCode != null) existing.supplierCode = supplierCode
                }
            }

            if (rows.isEmpty() && errors.isEmpty()) {
                return ImportResult.failure("Excel 中没有数据行")
            }
            if (rows.isEmpty()) {
                return ImportResult.failure(errors)
            }

            var updatedProducts = 0
            var skippedProducts = 0

            rows.forEach { (osn, row) ->
                val product = productMapper.selectOne(
                    QueryWrapper<ProductEntity>().eq("osn", osn)
                )
                if (product == null) {
                    skippedProducts++
                    errors += "款号 $osn：商品不存在，已跳过"
                    return@forEach
                }

                val supplier = row.supplier ?: product.supplier
                val supplierCode = row.supplierCode ?: product.supplierCode
                if (supplier == product.supplier && supplierCode == product.supplierCode) {
                    skippedProducts++
                    return@forEach
                }

                val patch = product.copy(
                    supplier = supplier,
                    supplierCode = supplierCode
                )
                patch.id = product.id
                productMapper.updateById(patch)
                updatedProducts++
            }

            if (updatedProducts == 0 && errors.isNotEmpty()) {
                return ImportResult.failure(errors)
            }

            return ImportResult(
                success = true,
                message = "供应商信息导入完成：更新商品 $updatedProducts 个，跳过 $skippedProducts 个",
                updatedProducts = updatedProducts,
                errors = errors
            )
        } finally {
            workbook.close()
        }
    }

    companion object {
        private val TEMPLATE_HEADERS = listOf("款号", "供应商", "供应商编码")
        private val TEMPLATE_WIDTHS = intArrayOf(20, 30, 20)
        private val TEMPLATE_NOTES = listOf(
            Triple("款号", "是", "必须与商品列表中已有商品的款号一致，不存在时该行跳过"),
            Triple("供应商", "否", "填写商品供应商名称；只填供应商编码时，供应商保留原值"),
            Triple("供应商编码", "否", "填写供应商编码；只填供应商时，供应商编码保留原值")
        )
    }
}
