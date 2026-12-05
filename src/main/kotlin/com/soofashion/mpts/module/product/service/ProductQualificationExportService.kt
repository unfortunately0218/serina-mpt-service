package com.soofashion.mpts.module.product.service

import com.soofashion.mpts.module.product.entity.ProductQualificationFabricEntity
import com.soofashion.mpts.module.product.entity.ProductQualificationReportEntity
import com.soofashion.mpts.module.product.vo.QualificationFileVO
import com.soofashion.mpts.module.storage.service.FileStorageService
import org.apache.poi.xwpf.usermodel.ParagraphAlignment
import org.apache.poi.xwpf.usermodel.TableWidthType
import org.apache.poi.xwpf.usermodel.UnderlinePatterns
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.poi.xwpf.usermodel.XWPFTable
import org.apache.poi.xwpf.usermodel.XWPFRun
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 商品资质导出：面料成分证明盖章模板（Word）与质检报告包（ZIP）
 */
@Service
class ProductQualificationExportService(
    private val qualificationService: ProductQualificationService,
    private val fileStorageService: FileStorageService
) {

    private val log = LoggerFactory.getLogger(ProductQualificationExportService::class.java)

    /**
     * 生成面料成分证明盖章模板：
     * 开头固定文案，两处空白填入公司名称与品牌名称；随后按款列出明细，末尾留盖章与日期位置。
     */
    fun exportWord(companyName: String, brandName: String, osns: List<String>): ByteArray {
        val products = qualificationService.productsByOsns(osns)
        if (products.isEmpty()) throw IllegalArgumentException("请先选择需要导出的款")

        val document = XWPFDocument()
        document.use {
            // 标题
            val title = document.createParagraph().apply {
                alignment = ParagraphAlignment.CENTER
                spacingAfter = 240
            }
            title.createRun().apply {
                setText("面料成分证明")
                isBold = true
                fontSize = 16
                setFontFamily("宋体", XWPFRun.FontCharRange.eastAsia)
                setFontFamily("Times New Roman")
            }

            // 您好：
            document.createParagraph().apply {
                spacingAfter = 120
            }.createRun().apply {
                setText("您好：")
                fontSize = 12
                setFontFamily("宋体", XWPFRun.FontCharRange.eastAsia)
            }

            // 固定文案，两处空白填入公司名称与品牌
            document.createParagraph().apply {
                indentationFirstLine = 480
                spacingBetween(360)
                setSpacingBetween(1.5)
            }.also { paragraph ->
                paragraph.createRun().baseRun("我司")
                paragraph.createRun().blankRun(companyName.trim().ifEmpty { "" }, underline = true)
                paragraph.createRun().baseRun("品牌")
                paragraph.createRun().blankRun(brandName.trim().ifEmpty { "" }, underline = true)
                paragraph.createRun().baseRun("，有部分款式使用相同面料，或产品仅委托检测成分/填充物，且质检报告存在对应关系，明细如下：")
            }

            // 明细表：按质检报告拆行，款号/颜色/部位/材质/报告编号
            val headers = listOf("款号", "颜色", "部位", "材质", "报告编号")
            val widths = listOf("20%", "14%", "14%", "28%", "24%")
            val reportByOsn = qualificationService.reportsByOsns(products.map { it.osn })
            val detailRows = products.flatMap { product ->
                val reports = reportByOsn[product.osn].orEmpty()
                if (reports.isEmpty()) {
                    listOf(listOf(product.osn, "全部", "全部", "", ""))
                } else {
                    reports.map { report ->
                        listOf(
                            product.osn,
                            report.colors.joinToString("、").ifEmpty { "全部" },
                            report.parts.joinToString("、").ifEmpty { "全部" },
                            report.material,
                            report.reportNo
                        )
                    }
                }
            }
            val table = document.createTable(detailRows.size + 1, headers.size)
            table.setWidth("100%")
            table.setWidthType(TableWidthType.PCT)
            table.setInsideHBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "000000")
            table.setInsideVBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "000000")
            table.setTopBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "000000")
            table.setBottomBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "000000")
            table.setLeftBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "000000")
            table.setRightBorder(XWPFTable.XWPFBorderType.SINGLE, 4, 0, "000000")

            val headerRow = table.getRow(0)
            headers.forEachIndexed { index, header ->
                val cell = headerRow.getCell(index)
                cell.setWidth(widths[index])
                cell.setWidthType(TableWidthType.PCT)
                cell.setColor("F2F2F2")
                cellParagraph(cell, header, bold = true, center = true)
            }

            detailRows.forEachIndexed { index, values ->
                val row = table.getRow(index + 1)
                values.forEachIndexed { col, value ->
                    val cell = row.getCell(col)
                    cell.setWidth(widths[col])
                    cell.setWidthType(TableWidthType.PCT)
                    cellParagraph(cell, value, bold = false, center = true)
                }
            }

            // 末尾：证明语 + 盖章区 + 日期
            document.createParagraph().apply {
                indentationFirstLine = 480
                spacingBefore = 240
            }.createRun().baseRun("特此证明")

            repeat(2) { document.createParagraph() }

            document.createParagraph().apply {
                alignment = ParagraphAlignment.RIGHT
            }.also { paragraph ->
                paragraph.createRun().baseRun("公司名称（盖章）：")
                paragraph.createRun().blankRun(companyName.trim(), underline = true)
            }
            document.createParagraph().apply {
                alignment = ParagraphAlignment.RIGHT
                spacingAfter = 120
            }.createRun().baseRun("日期：        年    月    日")

            val out = ByteArrayOutputStream()
            document.write(out)
            return out.toByteArray()
        }
    }

    /**
     * 生成质检报告包临时文件：每个款一个文件夹；
     * 标签图命名为「产品标识标签_N.ext」，其余（质检报告 + 面料证明）统一为「检验资料_N.ext」。
     *
     * 返回临时文件路径，由调用方负责在用完（或响应结束）后删除。
     */
    fun buildReportZip(osns: List<String>): Path {
        val products = qualificationService.productsByOsns(osns)
        if (products.isEmpty()) throw IllegalArgumentException("请先选择需要导出的款")
        val keys = products.map { it.osn }
        val reports = qualificationService.reportsByOsns(keys)
        val labels = qualificationService.labelFilesForExport(keys)
        val fabricFiles = qualificationService.fabricFilesByOsns(keys)

        val temp = Files.createTempFile("qualification-report-", ".zip")
        try {
            Files.newOutputStream(temp).use { fileOut ->
                ZipOutputStream(BufferedOutputStream(fileOut)).use { zip ->
                    products.forEach { product ->
                        val folder = sanitizePath(product.osn) + "/"
                        // 即使该款暂无任何文件，也生成空文件夹，保证每款一个目录
                        zip.putNextEntry(ZipEntry(folder))
                        zip.closeEntry()

                        labels[product.osn].orEmpty().forEachIndexed { index, entity ->
                            addEntry(zip, folder + "产品标识标签_${index + 1}${extensionOf(entity)}", entity.storageKey)
                        }

                        var seq = 0
                        reports[product.osn].orEmpty()
                            .filter { it.storageKey.isNotBlank() }
                            .forEach { entity ->
                                seq++
                                addEntry(zip, folder + "检验资料_$seq${extensionOf(entity)}", entity.storageKey)
                            }
                        fabricFiles[product.osn].orEmpty().forEach { entity ->
                            seq++
                            addEntry(zip, folder + "检验资料_$seq${extensionOf(entity)}", entity.storageKey)
                        }
                    }
                    zip.finish()
                }
            }
            return temp
        } catch (e: Exception) {
            runCatching { Files.deleteIfExists(temp) }
            throw e
        }
    }

    // ====================== 私有工具 ======================

    private fun addEntry(zip: ZipOutputStream, entryName: String, storageKey: String) {
        val key = fileStorageService.normalizeKey(storageKey)
        if (key.isBlank()) return
        var entryOpen = false
        try {
            fileStorageService.open(key).use { input ->
                zip.putNextEntry(ZipEntry(entryName))
                entryOpen = true
                input.copyTo(zip)
                zip.closeEntry()
                entryOpen = false
            }
        } catch (e: Exception) {
            // 读取中途失败时补关当前条目，避免后续 putNextEntry 抛「no current ZIP entry」
            if (entryOpen) runCatching { zip.closeEntry() }
            log.warn("导出质检报告包跳过文件：{}（{}）", entryName, e.message)
        }
    }

    private fun extensionOf(report: ProductQualificationReportEntity): String =
        extension(report.fileName, report.contentType, report.storageKey)

    private fun extensionOf(label: QualificationFileVO): String =
        extension(label.fileName, label.contentType, label.storageKey)

    private fun extensionOf(fabric: ProductQualificationFabricEntity): String =
        extension(fabric.fileName, fabric.contentType, fabric.storageKey)

    private fun extension(fileName: String, contentType: String, storageKey: String): String {
        val fromName = fileName.substringAfterLast('.', "").takeIf { it.isNotEmpty() && it.length <= 8 }
        if (fromName != null) return ".$fromName"
        val fromKey = storageKey.substringAfterLast('.', "").takeIf { it.isNotEmpty() && it.length <= 8 }
        if (fromKey != null) return ".$fromKey"
        val byType = when (contentType.lowercase()) {
            "application/pdf" -> ".pdf"
            "image/png" -> ".png"
            "image/jpeg", "image/jpg" -> ".jpg"
            "image/webp" -> ".webp"
            "image/gif" -> ".gif"
            "application/msword" -> ".doc"
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> ".docx"
            "application/vnd.ms-excel" -> ".xls"
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> ".xlsx"
            else -> ""
        }
        return byType.ifEmpty { ".bin" }
    }

    private fun sanitizePath(raw: String): String =
        raw.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_").ifEmpty { "未命名款" }

    private fun XWPFRun.baseRun(text: String) {
        setText(text)
        fontSize = 12
        setFontFamily("宋体", XWPFRun.FontCharRange.eastAsia)
        setFontFamily("Times New Roman")
    }

    private fun XWPFRun.blankRun(text: String, underline: Boolean) {
        setText(text.ifEmpty { "　　　　　　" })
        fontSize = 12
        setFontFamily("宋体", XWPFRun.FontCharRange.eastAsia)
        setFontFamily("Times New Roman")
        if (underline) setUnderline(UnderlinePatterns.SINGLE)
    }

    private fun cellParagraph(
        cell: org.apache.poi.xwpf.usermodel.XWPFTableCell,
        text: String,
        bold: Boolean,
        center: Boolean
    ) {
        val paragraph = cell.paragraphs.firstOrNull() ?: cell.addParagraph()
        if (center) paragraph.alignment = ParagraphAlignment.CENTER
        paragraph.spacingBetween(120)
        paragraph.createRun().apply {
            setText(text)
            isBold = bold
            fontSize = 10
            setFontFamily("宋体", XWPFRun.FontCharRange.eastAsia)
            setFontFamily("Times New Roman")
        }
    }

    private fun XWPFParagraph.spacingBetween(twips: Int) {
        spacingBefore = twips
        spacingAfter = twips
    }

    fun wordFileName(now: LocalDateTime = LocalDateTime.now()): String =
        "面料成分证明盖章模板_${now.format(FILE_STAMP)}.docx"

    fun zipFileName(now: LocalDateTime = LocalDateTime.now()): String =
        "商品资质质检报告包_${now.format(FILE_STAMP)}.zip"

    companion object {
        private val FILE_STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
    }
}
