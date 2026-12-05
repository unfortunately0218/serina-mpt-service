package com.soofashion.mpts.module.product.support

import org.springframework.web.multipart.MultipartFile
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream

/**
 * 内存 MultipartFile 实现
 *
 * 包装一个已落库（对象存储）文件的字节数组，使其能像前端直传的 MultipartFile
 * 一样被 [org.springframework.web.multipart.MultipartFile] 消费方（POI / Zip 流）使用。
 *
 * 字段名固定为 "file"，与直传导入接口保持一致。
 *
 * @param content 文件字节内容
 * @param fileName 原始文件名（含扩展名）
 * @param contentType MIME 类型（可空）
 */
class InMemoryMultipartFile(
    private val content: ByteArray,
    private val fileName: String,
    private val contentType: String? = null
) : MultipartFile {

    companion object {
        /**
         * 按对象存储 key 推导原始文件名：取 key 最后一段。
         */
        fun fileNameOf(key: String): String =
            key.substringAfterLast('/').ifBlank { "upload.bin" }
    }

    override fun getName(): String = "file"

    override fun getOriginalFilename(): String = fileName

    override fun getContentType(): String? = contentType

    override fun isEmpty(): Boolean = content.isEmpty()

    override fun getSize(): Long = content.size.toLong()

    override fun getBytes(): ByteArray = content

    override fun getInputStream(): InputStream = ByteArrayInputStream(content)

    override fun transferTo(dest: File) {
        dest.writeBytes(content)
    }
}
