package com.soofashion.mpts.module.storage.service

import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

/**
 * 内容寻址工具
 *
 * 存储 key 统一为 `md5.ext`：只保存内容摘要，不暴露业务目录/完整路径。
 * 相同内容天然去重，切换 Provider 时可用同一 key 直接定位文件。
 */
object ContentHash {

    private val MD5_KEY = Regex("""^[a-fA-F0-9]{32}(?:\.[a-zA-Z0-9]{1,10})?$""")
    private val EXT = Regex("""^[a-z0-9]{1,10}$""")
    private const val BUFFER_SIZE = 64 * 1024

    fun md5(bytes: ByteArray): String =
        MessageDigest.getInstance("MD5").digest(bytes).toHex()

    /** 流式计算 MD5（消费输入流，不关闭） */
    fun md5Of(input: InputStream): String {
        val digest = MessageDigest.getInstance("MD5")
        val buf = ByteArray(BUFFER_SIZE)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            digest.update(buf, 0, n)
        }
        return digest.digest().toHex()
    }

    fun md5OfFile(path: Path): String = Files.newInputStream(path).use { md5Of(it) }

    /** 由内容 hash + 原始文件名/存储 key 生成 `md5.ext` */
    fun key(hash: String, fileNameOrKey: String?): String {
        val ext = extOf(fileNameOrKey) ?: return hash
        return "$hash.$ext"
    }

    fun keyOf(bytes: ByteArray, fileName: String?): String = key(md5(bytes), fileName)

    fun extOf(name: String?): String? {
        val file = name?.substringAfterLast('/')?.substringAfterLast('\\')?.trim().orEmpty()
        if (file.isEmpty() || !file.contains('.')) return null
        val ext = file.substringAfterLast('.').lowercase()
        return ext.takeIf { EXT.matches(it) }
    }

    /** 是否已经是内容地址（md5 或 md5.ext） */
    fun isMd5Key(key: String): Boolean = MD5_KEY.matches(key.trim())

    /**
     * 是否内容寻址 key；云端对象前缀（如 `mpts/md5.jpg`）允许存在，
     * 但整体不得包含 `..`、协议头等可越权的路径片段。
     */
    fun isContentKey(key: String): Boolean {
        val value = key.trim()
        if (value.isEmpty() || value.contains("..") || value.contains("://")) return false
        return isMd5Key(value.substringAfterLast('/'))
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
