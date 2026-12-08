package com.soofashion.mpts.common.excel

import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.Path
import java.util.Comparator
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ZipExcelExtractorTest {

    @Test
    fun `GBK 中文条目名（无 UTF-8 标记）可回退解压`() {
        withTempDir { dir ->
            val zip = dir.resolve("gbk.zip")
            createZip(zip, Charset.forName("GBK"), "箱及仓位库存_2026-12-07.xlsx" to "a")
            val files = ZipExcelExtractor.extract(zip, dir)
            assertEquals(1, files.size)
            assertEquals("a", Files.readString(files[0]))
        }
    }

    @Test
    fun `UTF-8 中文条目名正常解压`() {
        withTempDir { dir ->
            val zip = dir.resolve("utf8.zip")
            createZip(zip, Charsets.UTF_8, "库存/箱及仓位库存.xlsx" to "b")
            val files = ZipExcelExtractor.extract(zip, dir)
            assertEquals(1, files.size)
            assertEquals("b", Files.readString(files[0]))
        }
    }

    @Test
    fun `忽略非 Excel 与 Office 临时文件`() {
        withTempDir { dir ->
            val zip = dir.resolve("mixed.zip")
            createZip(
                zip,
                Charsets.UTF_8,
                "说明.txt" to "x",
                "~\$库存.xlsx" to "y",
                "库存.xls" to "z"
            )
            val files = ZipExcelExtractor.extract(zip, dir)
            assertEquals(1, files.size)
            assertTrue(files[0].fileName.toString().endsWith(".xls"))
        }
    }

    private fun createZip(zip: Path, charset: Charset, vararg entries: Pair<String, String>) {
        ZipOutputStream(Files.newOutputStream(zip), charset).use { zos ->
            for ((name, content) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
    }

    private fun withTempDir(block: (Path) -> Unit) {
        val dir = Files.createTempDirectory("zip-extractor-test-")
        try {
            block(dir)
        } finally {
            runCatching {
                Files.walk(dir).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }
}
