package com.soofashion.mpts.common.excel

import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipInputStream

/**
 * 把 zip 中的 Excel 解压到临时目录。
 *
 * Windows 下部分导出工具写出的中文条目名是 GBK 编码且未置 UTF-8 标记，
 * JDK 的 ZipInputStream 按 UTF-8 解码会抛 "malformed input off : x, length : y"。
 * 这里按候选编码重试：失败时清理已落盘文件，换下一个编码重来。
 */
object ZipExcelExtractor {
    private val CHARSETS: List<Charset> = listOf(Charsets.UTF_8, Charset.forName("GBK"))

    fun extract(zipFile: Path, tempDir: Path): List<Path> {
        var lastError: Exception? = null
        for (charset in CHARSETS) {
            val created = ArrayList<Path>()
            try {
                return extractWith(zipFile, tempDir, charset, created)
            } catch (e: Exception) {
                created.forEach { runCatching { Files.deleteIfExists(it) } }
                if (!isEntryNameDecodingFailure(e)) throw e
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("无法解析压缩包")
    }

    private fun extractWith(
        zipFile: Path,
        tempDir: Path,
        charset: Charset,
        created: MutableList<Path>
    ): List<Path> {
        val result = ArrayList<Path>()
        Files.newInputStream(zipFile).use { input ->
            ZipInputStream(input, charset).use { zis ->
                var entry = zis.nextEntry
                var index = 0
                while (entry != null) {
                    val name = entry.name.substringAfterLast('/').lowercase()
                    if (!entry.isDirectory &&
                        (name.endsWith(".xlsx") || name.endsWith(".xls")) &&
                        !name.startsWith("~$")
                    ) {
                        val target = tempDir.resolve("entry-${index++}-$name")
                        created.add(target)
                        Files.newOutputStream(target).use { output -> zis.copyTo(output) }
                        result.add(target)
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
        return result
    }

    /** JDK 21 抛 IllegalArgumentException("malformed input …")，JDK 26 抛 ZipException("bad entry name") */
    private fun isEntryNameDecodingFailure(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            if (current is CharacterCodingException) return true
            val message = current.message?.lowercase().orEmpty()
            if (message.contains("malformed input") ||
                message.contains("bad entry name") ||
                message.contains("illegal utf-8")
            ) {
                return true
            }
            current = current.cause
        }
        return false
    }
}
