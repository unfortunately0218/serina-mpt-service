package com.soofashion.mpts.module.storage.provider

import com.soofashion.mpts.module.system.service.SysConfigService
import org.springframework.stereotype.Component
import java.io.InputStream
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption

/**
 * 本地磁盘存储 Provider
 *
 * sys_config：
 * - storage.local.base-path  落盘根目录（相对项目根，默认 uploads/product）
 * - storage.local.url-prefix 访问 URL 前缀（默认 /uploads，配合 WebConfig 静态映射）
 */
@Component
class LocalStorageProvider(
    private val sysConfigService: SysConfigService
) : StorageProvider {

    override fun type(): StorageType = StorageType.LOCAL

    private fun basePath(): Path {
        val base = sysConfigService.getValue(CFG_BASE_PATH, DEFAULT_BASE_PATH)
        return Paths.get(base).toAbsolutePath().normalize()
    }

    private fun urlPrefix(): String {
        return sysConfigService.getValue(CFG_URL_PREFIX, DEFAULT_URL_PREFIX).trimEnd('/')
    }

    /** 把 key 解析为落在 base 目录内的安全路径，防止目录穿越 */
    private fun resolve(key: String): Path {
        val clean = key.trim().trimStart('/').replace('\\', '/')
        require(clean.isNotBlank() && !clean.contains("://")) { "非法存储key：$key" }
        val target = basePath().resolve(clean).normalize()
        require(target.startsWith(basePath())) { "存储key越界：$key" }
        return target
    }

    override fun upload(key: String, input: InputStream, size: Long, contentType: String?): StoredObject {
        val target = resolve(key)
        Files.createDirectories(target.parent)
        Files.newOutputStream(target).use { out ->
            input.copyTo(out)
        }
        val actualSize = Files.size(target)
        return StoredObject(key = key, url = getUrl(key), size = actualSize, contentType = contentType)
    }

    override fun delete(key: String): Boolean {
        val target = resolve(key)
        if (!Files.exists(target)) return true
        return if (Files.isDirectory(target)) {
            Files.walk(target).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            true
        } else {
            Files.deleteIfExists(target)
        }
    }

    override fun exists(key: String): Boolean = Files.exists(resolve(key))

    override fun getUrl(key: String): String = "${urlPrefix()}/${key.trim().trimStart('/')}"

    /**
     * 写库前把"/uploads/... 或带域名的完整 URL"归一化为对象 key，
     * 保证 DB 只存 key、读取时统一经 [getUrl] 出 URL。
     */
    override fun toKey(raw: String): String {
        val v = raw.trim()
        val prefix = urlPrefix()
        val path = if (v.startsWith("http://", ignoreCase = true) ||
            v.startsWith("https://", ignoreCase = true)
        ) {
            runCatching { java.net.URI(v).path }.getOrNull() ?: return v
        } else {
            v
        }
        return if (path.startsWith("$prefix/")) path.substring(prefix.length + 1) else v
    }

    /** 历史数据可能已存完整 URL（/uploads/...），读取时原样返回避免双前缀 */
    override fun toDisplayUrl(raw: String): String {
        val v = raw.trim()
        if (v.startsWith("http://", true) || v.startsWith("https://", true)) return v
        if (v.startsWith("${urlPrefix()}/")) return v
        return getUrl(v)
    }

    /**
     * 本地存储没有官方图片处理，仍由后端按目标尺寸压缩后返回。
     * 外部完整 URL 无法后端处理，原样返回交给浏览器。
     */
    override fun thumbnailUrl(raw: String, width: Int, height: Int): String {
        val v = raw.trim()
        if (v.isEmpty()) return v
        if (v.startsWith("http://", true) || v.startsWith("https://", true)) return v
        val key = toKey(v)
        val encoded = URLEncoder.encode(key, StandardCharsets.UTF_8).replace("+", "%20")
        return "${urlPrefix()}/thumb?key=$encoded&width=$width&height=$height"
    }

    override fun openInputStream(key: String): InputStream = Files.newInputStream(resolve(key))

    companion object {
        const val CFG_BASE_PATH = "storage.local.base-path"
        const val DEFAULT_BASE_PATH = "uploads/product"
        const val CFG_URL_PREFIX = "storage.local.url-prefix"
        const val DEFAULT_URL_PREFIX = "/uploads"
    }
}
