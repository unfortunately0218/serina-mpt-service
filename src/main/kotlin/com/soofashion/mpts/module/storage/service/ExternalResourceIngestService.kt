package com.soofashion.mpts.module.storage.service

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL
import javax.imageio.ImageIO

/**
 * 外链资源入库：先把外链下载到自有存储，再返回存储 key，禁止把 http(s) 地址直接写进业务表。
 *
 * 安全约束：
 * - 仅 http/https、标准端口；
 * - 域名解析结果不得指向内网/本机/链路本地地址（降低 SSRF）；
 * - 不跟随 3xx 跳转（避免白名单/校验被跳转绕过）；
 * - 体积与超时受限。
 */
@Service
class ExternalResourceIngestService(
    private val fileStorageService: FileStorageService
) {

    private val log = LoggerFactory.getLogger(ExternalResourceIngestService::class.java)

    fun isExternal(raw: String): Boolean {
        val value = raw.trim()
        return value.startsWith("http://", ignoreCase = true) || value.startsWith("https://", ignoreCase = true)
    }

    /**
     * 下载外链图片并按内容寻址存入当前存储 Provider，返回 `md5.ext`。
     * 下载/校验失败抛 IllegalArgumentException，调用方不得回退为保存原始 URL。
     */
    fun ingestImage(url: String, bizType: String, creator: String): String {
        val downloaded = download(url)
        val image = runCatching { ImageIO.read(downloaded.bytes.inputStream()) }.getOrNull()
            ?: throw IllegalArgumentException("外链不是有效图片：${url.take(200)}")
        if (image.width <= 0 || image.height <= 0) {
            throw IllegalArgumentException("外链图片尺寸异常：${url.take(200)}")
        }
        val ext = extensionOf(url, downloaded.contentType)
        val contentType = downloaded.contentType?.takeIf { it.startsWith("image/") } ?: contentTypeOf(ext)
        val key = fileStorageService.contentKeyOf(downloaded.bytes, "img.$ext")
        val stored = fileStorageService.store(key, downloaded.bytes, contentType)
        fileStorageService.upsertRecord(
            hash = ContentHash.md5(downloaded.bytes),
            fileName = "img.$ext",
            stored = stored,
            bizType = bizType,
            creator = creator
        )
        return stored.key
    }

    private class Downloaded(val bytes: ByteArray, val contentType: String?)

    private fun download(rawUrl: String): Downloaded {
        val url = rawUrl.trim()
        if (url.length > MAX_URL_LENGTH) throw IllegalArgumentException("外链地址过长")
        val uri = runCatching { URI(url) }.getOrElse { throw IllegalArgumentException("外链地址不合法") }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") throw IllegalArgumentException("仅支持 http/https 外链")
        val host = uri.host ?: throw IllegalArgumentException("外链缺少主机名")
        if (uri.port != -1 && uri.port != 80 && uri.port != 443) {
            throw IllegalArgumentException("外链端口不受支持")
        }
        if (!isPublicHost(host)) throw IllegalArgumentException("外链主机不可访问：$host")

        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000
            readTimeout = 15000
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", "Mozilla/5.0 (compatible; mpts-ingest/1.0)")
        }
        try {
            if (conn.responseCode !in 200..299) {
                throw IllegalArgumentException("外链下载失败（HTTP ${conn.responseCode}）")
            }
            if (conn.contentLengthLong > MAX_BYTES) throw IllegalArgumentException("外链文件超过 ${MAX_BYTES / 1024 / 1024}MB")
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            conn.inputStream.use { input ->
                var total = 0
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BYTES) throw IllegalArgumentException("外链文件超过 ${MAX_BYTES / 1024 / 1024}MB")
                    out.write(buffer, 0, n)
                }
            }
            val bytes = out.toByteArray()
            if (bytes.isEmpty()) throw IllegalArgumentException("外链内容为空")
            return Downloaded(bytes, conn.contentType?.substringBefore(';')?.trim()?.lowercase())
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            log.warn("外链下载异常 url={}: {}", url.take(200), e.message)
            throw IllegalArgumentException("外链下载异常：${e.message}")
        } finally {
            conn.disconnect()
        }
    }

    private fun isPublicHost(host: String): Boolean {
        val lower = host.lowercase()
        if (lower == "localhost" || lower.endsWith(".localhost")) return false
        return runCatching {
            val addresses = InetAddress.getAllByName(host)
            addresses.isNotEmpty() && addresses.all { address ->
                val bytes = address.address
                !address.isAnyLocalAddress &&
                    !address.isLoopbackAddress &&
                    !address.isLinkLocalAddress &&
                    !address.isSiteLocalAddress &&
                    !address.isMulticastAddress &&
                    !(bytes.size == 16 && (bytes[0].toInt() and 0xfe) == 0xfc)
            }
        }.getOrDefault(false)
    }

    private fun extensionOf(url: String, contentType: String?): String {
        val fromType = when (contentType) {
            "image/jpeg", "image/jpg", "image/pjpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            "image/bmp" -> "bmp"
            else -> null
        }
        if (fromType != null) return fromType
        val path = runCatching { URI(url).path.orEmpty() }.getOrDefault("")
        val ext = path.substringAfterLast('.', "").lowercase()
        return ext.takeIf { it in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp") }
            ?.replace("jpeg", "jpg")
            ?: "jpg"
    }

    private fun contentTypeOf(ext: String): String = when (ext) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        else -> "image/jpeg"
    }

    companion object {
        private const val MAX_URL_LENGTH = 2048
        private const val MAX_BYTES = 20L * 1024 * 1024
    }
}
