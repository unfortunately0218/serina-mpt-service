package com.soofashion.mpts.module.product.support

import org.springframework.web.multipart.MultipartFile
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * 落盘版 MultipartFile。
 *
 * 对象存储里的导入文件可能是几百 MB 的 Excel，直接 readAllBytes 会整份常驻堆，
 * 叠加 POI 解析后极易 OOM。这里只把文件流式复制到本地临时文件，
 * 解析侧按需打开文件流，内存占用与文件大小无关。
 *
 * 使用方必须调用 [close] 清理临时文件（或用 use {}）。
 */
class TempFileMultipartFile(
    val path: Path,
    private val fileName: String,
    private val contentType: String? = null
) : MultipartFile, AutoCloseable {

    companion object {
        /** 按对象存储 key 推导原始文件名：取 key 最后一段 */
        fun fileNameOf(key: String): String =
            key.substringAfterLast('/').ifBlank { "upload.bin" }

        /** 流式落盘：把输入流复制到临时文件 */
        fun of(input: InputStream, fileName: String, suffix: String = ".tmp"): TempFileMultipartFile {
            val temp = Files.createTempFile("mpts-import-", suffix)
            try {
                input.use { source -> Files.newOutputStream(temp).use { source.copyTo(it) } }
                return TempFileMultipartFile(temp, fileName)
            } catch (e: Exception) {
                runCatching { Files.deleteIfExists(temp) }
                throw e
            }
        }

        fun of(file: Path, fileName: String): TempFileMultipartFile =
            TempFileMultipartFile(file, fileName)
    }

    override fun getName(): String = "file"

    override fun getOriginalFilename(): String = fileName

    override fun getContentType(): String? = contentType

    override fun isEmpty(): Boolean = runCatching { Files.size(path) == 0L }.getOrDefault(true)

    override fun getSize(): Long = runCatching { Files.size(path) }.getOrDefault(0L)

    /** 仅小文件使用；导入链路请走 [getInputStream] */
    override fun getBytes(): ByteArray = Files.readAllBytes(path)

    override fun getInputStream(): InputStream = Files.newInputStream(path)

    override fun transferTo(dest: File) {
        Files.copy(path, dest.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }

    override fun close() {
        runCatching { Files.deleteIfExists(path) }
    }
}
