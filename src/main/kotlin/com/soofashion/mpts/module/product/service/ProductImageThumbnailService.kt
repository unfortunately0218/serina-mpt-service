package com.soofashion.mpts.module.product.service

import com.soofashion.mpts.module.storage.service.FileStorageService
import jakarta.annotation.PreDestroy
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 商品图片缩略图：按目标显示尺寸高质量压缩后返回，避免浏览器直接缩小大图产生锯齿。
 *
 * 两级缓存：JVM 内存 LRU + 服务器磁盘，磁盘缓存跨重启保留，重复加载不再解码原图。
 * 列表场景先 [warmUp] 投递到有界线程池异步预热，避免首屏同时解码大量图片拖慢接口。
 */
@Service
class ProductImageThumbnailService(
    private val fileStorageService: FileStorageService,
    @Value("\${product.thumb.cache-dir:uploads/thumb-cache}") cacheDir: String
) {

    private val log = LoggerFactory.getLogger(ProductImageThumbnailService::class.java)

    private val cache: MutableMap<String, ByteArray> = Collections.synchronizedMap(
        object : LinkedHashMap<String, ByteArray>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean =
                size > MAX_CACHE_ENTRIES
        }
    )

    /** 磁盘缓存根目录，按缓存 key 的 SHA-256 落盘 */
    private val cacheRoot: Path = Paths.get(cacheDir).toAbsolutePath().normalize()

    /** 缩略图生成队列：限制并发，队列满时丢弃预热任务，避免拖垮接口线程 */
    private val executor = ThreadPoolExecutor(
        WORKER_CORE_SIZE,
        WORKER_MAX_SIZE,
        60L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(WARMUP_QUEUE_CAPACITY),
        { r ->
            Thread(r, "thumb-worker").apply { isDaemon = true }
        }
    )

    /** 已投递但未完成的预热任务，避免重复入队 */
    private val warming = ConcurrentHashMap.newKeySet<String>()

    /** 生成失败后的冷却时间，避免源文件缺失时每次翻页都重复解码 */
    private val failedUntil = ConcurrentHashMap<String, Long>()

    private fun isRecentlyFailed(cacheKey: String): Boolean =
        (failedUntil[cacheKey] ?: 0L) > System.currentTimeMillis()

    private fun markFailed(cacheKey: String) {
        failedUntil[cacheKey] = System.currentTimeMillis() + FAILURE_COOLDOWN_MS
    }

    /** 分段锁，避免同一缩略图并发重复生成，同时不阻塞不同图片 */
    private val locks = Array(64) { Any() }

    private fun lockFor(key: String): Any = locks[(key.hashCode() and Int.MAX_VALUE) % locks.size]

    @PreDestroy
    fun shutdown() {
        executor.shutdownNow()
    }

    /**
     * 异步预热：列表返回缩略图 URL 时提前排队生成，浏览器真正请求时直接命中磁盘缓存。
     */
    fun warmUp(rawKey: String, width: Int, height: Int, version: String? = null) {
        val key = resolveKey(rawKey) ?: return
        val cacheKey = "$key|$width|$height|${version.orEmpty()}"
        if (cache.containsKey(cacheKey) || diskFile(cacheKey).let { Files.exists(it) }) return
        if (isRecentlyFailed(cacheKey) || !warming.add(cacheKey)) return
        try {
            executor.execute {
                try {
                    thumbnail(rawKey, width, height, version)
                } finally {
                    warming.remove(cacheKey)
                }
            }
        } catch (_: RejectedExecutionException) {
            warming.remove(cacheKey)
            log.debug("缩略图预热队列已满，跳过 key={}", key)
        }
    }

    fun thumbnail(rawKey: String, width: Int, height: Int, version: String?): ByteArray? {
        val key = resolveKey(rawKey) ?: return null
        val cacheKey = "$key|$width|$height|${version.orEmpty()}"
        cache[cacheKey]?.let { return it }
        readDisk(cacheKey)?.let {
            cache[cacheKey] = it
            return it
        }

        synchronized(lockFor(cacheKey)) {
            cache[cacheKey]?.let { return it }
            readDisk(cacheKey)?.let {
                cache[cacheKey] = it
                return it
            }

            val source = try {
                fileStorageService.open(key).use { ImageIO.read(it) }
            } catch (e: Exception) {
                log.warn("缩略图原图读取失败 key={}: {}", key, e.message)
                markFailed(cacheKey)
                return null
            } ?: run {
                markFailed(cacheKey)
                return null
            }

            val bytes = try {
                encodeJpeg(drawCover(source, width, height))
            } catch (e: Exception) {
                log.warn("缩略图生成失败 key={}: {}", key, e.message)
                markFailed(cacheKey)
                return null
            }
            failedUntil.remove(cacheKey)
            cache[cacheKey] = bytes
            writeDisk(cacheKey, bytes)
            return bytes
        }
    }

    /**
     * 外链图片（唯品会 vpimg CDN 等）按目标尺寸压缩：
     * 只允许白名单域名，避免把缩略图接口变成任意 URL 代理。
     */
    fun thumbnailFromUrl(rawUrl: String, width: Int, height: Int): ByteArray? {
        val url = rawUrl.trim()
        if (!isAllowedExternal(url)) return null
        val cacheKey = "url:$url|$width|$height"
        cache[cacheKey]?.let { return it }
        readDisk(cacheKey)?.let {
            cache[cacheKey] = it
            return it
        }

        synchronized(lockFor(cacheKey)) {
            cache[cacheKey]?.let { return it }
            readDisk(cacheKey)?.let {
                cache[cacheKey] = it
                return it
            }

            val source = try {
                download(url)?.use { ImageIO.read(it) }
            } catch (e: Exception) {
                log.warn("外链图片读取失败 url={}: {}", url, e.message)
                null
            } ?: run {
                markFailed(cacheKey)
                return null
            }

            val bytes = try {
                encodeJpeg(drawCover(source, width, height))
            } catch (e: Exception) {
                log.warn("外链缩略图生成失败 url={}: {}", url, e.message)
                markFailed(cacheKey)
                return null
            }
            failedUntil.remove(cacheKey)
            cache[cacheKey] = bytes
            writeDisk(cacheKey, bytes)
            return bytes
        }
    }

    /** 磁盘缓存文件：键做 SHA-256 后落盘，避免 key 里的路径/URL 字符 */
    private fun diskFile(cacheKey: String): Path {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(cacheKey.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return cacheRoot.resolve("${digest.take(2)}/$digest.jpg")
    }

    private fun readDisk(cacheKey: String): ByteArray? = try {
        val file = diskFile(cacheKey)
        if (Files.isRegularFile(file)) Files.readAllBytes(file) else null
    } catch (e: Exception) {
        log.debug("读取缩略图磁盘缓存失败: {}", e.message)
        null
    }

    private fun writeDisk(cacheKey: String, bytes: ByteArray) {
        try {
            val target = diskFile(cacheKey)
            Files.createDirectories(target.parent)
            val temp = Files.createTempFile(target.parent, "thumb-", ".tmp")
            Files.write(temp, bytes)
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Exception) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Exception) {
            log.warn("写入缩略图磁盘缓存失败: {}", e.message)
        }
    }

    private fun isAllowedExternal(url: String): Boolean = try {
        val uri = URI(url)
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        scheme in setOf("http", "https") && host != null && EXTERNAL_HOST_PATTERN.matches(host)
    } catch (_: Exception) {
        false
    }

    private fun download(url: String): ByteArrayInputStream? {
        val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
            connectTimeout = 4000
            readTimeout = 8000
            // 不跟随跳转：白名单域名上的跳转可被利用绕过主域名校验
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", "Mozilla/5.0 (compatible; mpts-thumb/1.0)")
        }
        try {
            if (conn.responseCode !in 200..299) return null
            if (conn.contentLengthLong > MAX_EXTERNAL_BYTES) {
                log.warn("外链图片过大，跳过压缩 url={} size={}", url, conn.contentLengthLong)
                return null
            }
            val bytes = conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > MAX_EXTERNAL_BYTES) return null
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
            return ByteArrayInputStream(bytes)
        } finally {
            conn.disconnect()
        }
    }

    /** 兼容历史完整 URL 与相对 key，统一还原为存储 key */    private fun resolveKey(raw: String): String? {
        var value = fileStorageService.normalizeKey(raw.trim())
        if (value.isBlank()) return null
        if (value.startsWith("http://", true) || value.startsWith("https://", true)) {
            value = try {
                URI(value).path.orEmpty().trimStart('/')
            } catch (_: Exception) {
                return null
            }
        }
        if (value.startsWith("uploads/")) value = value.removePrefix("uploads/")
        return value.ifBlank { null }
    }

    /** 缩略图按 cover 规则裁切；大比例缩小时先逐级减半，再做最终双三次采样 */
    private fun drawCover(source: BufferedImage, width: Int, height: Int): BufferedImage {
        var current = source
        while (current.width > width * 2 && current.height > height * 2) {
            current = scaleOnce(
                current,
                max(1, current.width / 2),
                max(1, current.height / 2)
            )
        }

        val canvas = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = canvas.createGraphics()
        try {
            g.color = Color.WHITE
            g.fillRect(0, 0, width, height)
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val scale = max(width.toDouble() / current.width, height.toDouble() / current.height)
            val drawWidth = (current.width * scale).roundToInt()
            val drawHeight = (current.height * scale).roundToInt()
            g.drawImage(current, (width - drawWidth) / 2, (height - drawHeight) / 2, drawWidth, drawHeight, null)
        } finally {
            g.dispose()
        }
        return canvas
    }

    private fun scaleOnce(source: BufferedImage, width: Int, height: Int): BufferedImage {
        val out = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        try {
            g.color = Color.WHITE
            g.fillRect(0, 0, width, height)
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.drawImage(source, 0, 0, width, height, null)
        } finally {
            g.dispose()
        }
        return out
    }

    private fun encodeJpeg(image: BufferedImage): ByteArray {
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        try {
            val param = writer.defaultWriteParam.apply {
                compressionMode = ImageWriteParam.MODE_EXPLICIT
                compressionQuality = 0.9f
            }
            return ByteArrayOutputStream().use { out ->
                ImageIO.createImageOutputStream(out).use { imageOut ->
                    writer.output = imageOut
                    writer.write(null, IIOImage(image, null, null), param)
                }
                out.toByteArray()
            }
        } finally {
            writer.dispose()
        }
    }

    companion object {
        private const val MAX_CACHE_ENTRIES = 500

        /** 缩略图生成并发数：低配机器避免图片解码占满 CPU */
        private const val WORKER_CORE_SIZE = 2
        private const val WORKER_MAX_SIZE = 4

        /** 预热队列上限，超出直接跳过，等浏览器请求时再同步生成 */
        private const val WARMUP_QUEUE_CAPACITY = 2000

        /** 源文件读取/生成失败后的冷却时间：10 分钟 */
        private const val FAILURE_COOLDOWN_MS = 10 * 60 * 1000L

        /** 外链图片体积上限 8MB */
        private const val MAX_EXTERNAL_BYTES = 8 * 1024 * 1024L

        /** 允许压缩的外链域名：唯品会 CDN */
        private val EXTERNAL_HOST_PATTERN =
            Regex("^([a-z0-9-]+\\.)*vpimg[0-9]*\\.com$")
    }
}
