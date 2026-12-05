package com.soofashion.mpts.module.product.service

import com.soofashion.mpts.module.storage.service.FileStorageService
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.text.PDFTextStripper
import org.springframework.stereotype.Service

/**
 * 质检报告编号识别。
 *
 * 报告编号一般印在首页顶部，不同检测机构格式不一（ZBJC26003262、IST26436505、
 * DC26033968ZN0、2613211826 等）。优先读 PDF 首页文本，扫描件无文本时回退文件名，
 * 识别不到返回空串，由用户手填。
 */
@Service
class ReportNoDetector(
    private val fileStorageService: FileStorageService
) {

    fun detect(storageKey: String?, fileName: String?): String {
        val key = fileStorageService.normalizeKey(storageKey.orEmpty())
        val text = if (key.lowercase().endsWith(".pdf")) extractText(key) else ""
        val lines = topLines(text)

        labeledNumber(text)?.let { return it }
        lines.firstNotNullOfOrNull { line -> LETTER_DIGIT.find(line)?.value?.let(::normalize) }
            ?.let { return it }
        fileNameNumber(fileName)?.let { return it }
        lines.firstNotNullOfOrNull { line -> firstPlausibleDigits(line) }?.let { return it }
        LETTER_DIGIT.find(text)?.value?.let { return normalize(it) }
        return ""
    }

    private fun extractText(key: String): String = runCatching {
        fileStorageService.open(key).use { input ->
            PDDocument.load(input).use { doc ->
                PDFTextStripper().apply {
                    sortByPosition = true
                    startPage = 1
                    endPage = minOf(2, doc.numberOfPages)
                }.getText(doc)
            }
        }
    }.getOrDefault("")

    private fun topLines(text: String): List<String> =
        text.replace('\u00A0', ' ')
            .replace('\u3000', ' ')
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(30)

    /** 「报告编号：ZBJC26003262」这类带标签的写法最可靠 */
    private fun labeledNumber(text: String): String? {
        val match = LABELED.find(text) ?: return null
        val raw = match.groupValues[1].trim()
        LETTER_DIGIT.find(raw)?.let { return normalize(it.value) }
        DIGITS.find(raw)?.let { return it.value }
        return raw.split(Regex("\\s+")).firstOrNull()
            ?.trimEnd('.', ',', ';', ':', '：', '。')
            ?.takeIf { it.length in 6..30 }
            ?.let(::normalize)
    }

    private fun fileNameNumber(fileName: String?): String? {
        val base = fileName?.substringBeforeLast('.')?.trim().orEmpty()
        if (base.isEmpty()) return null
        LETTER_DIGIT.find(base)?.let { return normalize(it.value) }
        return DIGITS.findAll(base).map { it.value }.firstOrNull { plausible(it, base) }
    }

    private fun firstPlausibleDigits(line: String): String? =
        DIGITS.findAll(line).map { it.value }.firstOrNull { plausible(it, line) }

    private fun plausible(token: String, line: String): Boolean {
        if (token.length !in 8..12) return false
        // 手机号 / 带区号座机
        if (token.length >= 10 && token.startsWith("1")) return false
        if (PHONE_CONTEXT.containsMatchIn(line)) return false
        // 20260722 这类紧凑日期
        if (token.length == 8 && (token.startsWith("19") || token.startsWith("20"))) {
            val month = token.substring(4, 6).toIntOrNull() ?: 0
            val day = token.substring(6, 8).toIntOrNull() ?: 0
            if (month in 1..12 && day in 1..31) return false
        }
        return true
    }

    private fun normalize(value: String): String = value.replace(" ", "").trim()

    companion object {
        private val LETTER_DIGIT =
            Regex("""(?<![A-Za-z0-9])([A-Za-z]{2,6}[- ]?\d{6,}[A-Za-z0-9]{0,6})(?![A-Za-z0-9])""")
        private val DIGITS = Regex("""(?<!\d)(\d{8,12})(?!\d)""")
        private val LABELED = Regex(
            """(?:报告编号|报告号码|报告号|检验编号|检测编号|证书编号|样品编号|report\s*(?:no\.?|number))\s*[:：]?\s*([A-Za-z0-9][A-Za-z0-9 ._/-]{4,29})""",
            RegexOption.IGNORE_CASE
        )
        private val PHONE_CONTEXT =
            Regex("""(?i)tel|fax|phone|mobile|电话|传真|联系方式|http|www""")
    }
}
