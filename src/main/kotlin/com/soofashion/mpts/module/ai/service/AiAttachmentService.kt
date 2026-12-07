package com.soofashion.mpts.module.ai.service

import com.soofashion.mpts.module.storage.service.ContentHash
import com.soofashion.mpts.module.storage.service.FileStorageService
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.springframework.stereotype.Service
import org.springframework.web.multipart.MultipartFile
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * AI 聊天附件：上传存储、图片转 base64、文档文本提取。
 */
@Service
class AiAttachmentService(
    private val fileStorageService: FileStorageService
) {

    data class AttachmentDTO(
        val key: String,
        val name: String? = null,
        val size: Long? = null,
        val type: String? = null,
        /** image / document */
        val kind: String? = null,
        val url: String? = null
    )

    data class ResolvedContent(
        val textAddon: String = "",
        val images: List<String> = emptyList()
    )

    companion object {
        private const val IMAGE_MAX_BYTES = 5L * 1024 * 1024
        private const val DOC_MAX_BYTES = 20L * 1024 * 1024
        private const val DOC_TEXT_MAX = 20_000
        private const val TOTAL_TEXT_MAX = 40_000
        private const val MAX_IMAGES_FOR_LLM = 3

        private val IMAGE_TYPES = mapOf(
            "jpg" to "image/jpeg",
            "jpeg" to "image/jpeg",
            "png" to "image/png",
            "webp" to "image/webp",
            "gif" to "image/gif"
        )
        private val DOC_TYPES = mapOf(
            "pdf" to "application/pdf",
            "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "xls" to "application/vnd.ms-excel",
            "txt" to "text/plain",
            "md" to "text/markdown",
            "csv" to "text/csv",
            "json" to "application/json"
        )
    }

    fun upload(file: MultipartFile): AttachmentDTO {
        if (file.isEmpty) throw IllegalArgumentException("文件为空")

        val name = (file.originalFilename ?: "file").substringAfterLast('/').substringAfterLast('\\')
        val ext = name.substringAfterLast('.', "").lowercase()
        val imageType = IMAGE_TYPES[ext]
        val docType = DOC_TYPES[ext]
        if (imageType == null && docType == null) {
            throw IllegalArgumentException("仅支持图片(jpg/jpeg/png/webp/gif)或文档(pdf/docx/xlsx/xls/txt/md/csv/json)")
        }
        val kind = if (imageType != null) "image" else "document"
        val max = if (kind == "image") IMAGE_MAX_BYTES else DOC_MAX_BYTES
        if (file.size > max) {
            throw IllegalArgumentException(if (kind == "image") "图片不能超过 5MB" else "文档不能超过 20MB")
        }

        val bytes = file.bytes
        if (kind == "document" && ext != "json") {
            // 上传时先试解析一次，避免聊天时才发现无法读取
            val text = extractText(bytes, ext)
            if (text.isBlank()) throw IllegalArgumentException("未能从该文档中提取到文字，可能为扫描件或空文档")
        }

        val contentType = imageType ?: docType!!
        val key = fileStorageService.contentKeyOf(bytes, "chat.$ext")
        val stored = fileStorageService.store(key, bytes, contentType)
        fileStorageService.upsertRecord(
            hash = ContentHash.md5(bytes),
            fileName = "chat.$ext",
            stored = stored,
            bizType = "ai-attachment",
            creator = "ai"
        )

        return AttachmentDTO(
            key = key,
            name = name,
            size = file.size,
            type = contentType,
            kind = kind,
            url = fileStorageService.getUrl(key)
        )
    }

    /**
     * 解析附件，供发送给模型使用：图片转 data URL，文档提取文字。
     * 非法 key（非 md5.ext）直接忽略，避免路径注入。
     */
    fun resolve(attachments: List<AttachmentDTO>): ResolvedContent {
        val texts = StringBuilder()
        val images = mutableListOf<String>()
        attachments.forEach { att ->
            val key = att.key.trim()
            if (!ContentHash.isContentKey(key)) return@forEach
            val kind = att.kind ?: if (IMAGE_TYPES.containsKey(key.substringAfterLast('.', ""))) "image" else "document"
            if (kind == "image") {
                if (images.size >= MAX_IMAGES_FOR_LLM) return@forEach
                runCatching {
                    val bytes = fileStorageService.open(key).use { it.readBytes() }
                    val mime = IMAGE_TYPES[key.substringAfterLast('.', "")] ?: "image/jpeg"
                    "data:$mime;base64," + Base64.getEncoder().encodeToString(bytes)
                }.getOrNull()?.let { images.add(it) }
            } else {
                val text = runCatching {
                    val bytes = fileStorageService.open(key).use { it.readBytes() }
                    extractText(bytes, key.substringAfterLast('.', ""))
                }.getOrDefault("")
                if (text.isBlank()) {
                    texts.appendLine("【附件：${att.name ?: key}】未能提取到文字内容")
                } else {
                    val limited = text.take(DOC_TEXT_MAX)
                    texts.appendLine("【附件：${att.name ?: key}】")
                    texts.appendLine(limited)
                    if (text.length > DOC_TEXT_MAX) texts.appendLine("（附件内容过长，已截断）")
                }
                if (texts.length > TOTAL_TEXT_MAX) return@forEach
            }
        }
        return ResolvedContent(texts.toString().take(TOTAL_TEXT_MAX), images)
    }

    private fun extractText(bytes: ByteArray, ext: String): String = when (ext) {
        "txt", "md", "csv" -> decodeText(bytes)
        "json" -> decodeText(bytes)
        "docx" -> extractDocx(bytes)
        "xlsx", "xls" -> extractExcel(bytes)
        "pdf" -> extractPdf(bytes)
        else -> ""
    }

    private fun decodeText(bytes: ByteArray): String {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            String(bytes, charset("GB18030"))
        }.replace("\u0000", "")
    }

    private fun extractDocx(bytes: ByteArray): String =
        XWPFDocument(ByteArrayInputStream(bytes)).use { doc ->
            buildString {
                doc.paragraphs.forEach { p ->
                    if (p.text.isNotBlank()) appendLine(p.text)
                }
                doc.tables.forEach { table ->
                    table.rows.forEach { row ->
                        appendLine(row.tableCells.joinToString(" | ") { it.text.replace("\n", " ").trim() })
                    }
                }
            }
        }

    private fun extractExcel(bytes: ByteArray): String =
        WorkbookFactory.create(ByteArrayInputStream(bytes)).use { workbook ->
            val formatter = DataFormatter()
            buildString {
                for (sheetIdx in 0 until minOf(workbook.numberOfSheets, 10)) {
                    val sheet = workbook.getSheetAt(sheetIdx)
                    appendLine("【工作表：${sheet.sheetName}】")
                    var rowCount = 0
                    for (row in sheet) {
                        if (rowCount++ >= 500) {
                            appendLine("（行数过多，已截断）")
                            break
                        }
                        val line = row.mapNotNull { cell ->
                            runCatching { formatter.formatCellValue(cell) }.getOrNull()?.takeIf { it.isNotBlank() }
                        }.joinToString(" | ")
                        if (line.isNotBlank()) appendLine(line)
                    }
                }
            }
        }

    private fun extractPdf(bytes: ByteArray): String =
        PDDocument.load(bytes).use { doc ->
            if (doc.numberOfPages > 100) {
                throw IllegalArgumentException("PDF 页数过多（最多 100 页）")
            }
            PDFTextStripper().apply { sortByPosition = true }.getText(doc)
        }
}
