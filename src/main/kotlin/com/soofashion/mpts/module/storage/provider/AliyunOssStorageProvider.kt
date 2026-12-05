package com.soofashion.mpts.module.storage.provider

import com.aliyun.oss.OSS
import com.aliyun.oss.OSSClientBuilder
import com.aliyun.oss.model.ObjectMetadata
import com.soofashion.mpts.module.system.service.SysConfigService
import org.springframework.stereotype.Component
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * 阿里云 OSS 存储 Provider
 *
 * sys_config：
 * - storage.aliyun.endpoint          地域节点（如 oss-cn-hangzhou.aliyuncs.com，可带 https://）
 * - storage.aliyun.access-key-id     AccessKey ID
 * - storage.aliyun.access-key-secret AccessKey Secret
 * - storage.aliyun.bucket-name       Bucket 名称
 * - storage.aliyun.url-prefix        自定义域名/CDN 前缀（可选，为空用默认公有域名）
 * - storage.aliyun.key-prefix        对象前缀（可选，新文件存为 prefix/md5.ext，由 FileStorageService 拼接）
 */
@Component
class AliyunOssStorageProvider(
    private val sysConfigService: SysConfigService
) : StorageProvider {

    @Volatile
    private var client: OSS? = null

    @Volatile
    private var fingerprint: String = ""

    override fun type(): StorageType = StorageType.ALIYUN

    private data class Config(
        val endpoint: String,
        val accessKeyId: String,
        val accessKeySecret: String,
        val bucket: String,
        val urlPrefix: String
    ) {
        fun ready() = endpoint.isNotBlank() && accessKeyId.isNotBlank()
            && accessKeySecret.isNotBlank() && bucket.isNotBlank()
    }

    private fun loadConfig(): Config {
        val endpoint = sysConfigService.getValue(CFG_ENDPOINT, "").trim()
        val urlPrefix = sysConfigService.getValue(CFG_URL_PREFIX, "").trim().trimEnd('/')
        return Config(
            endpoint = endpoint,
            accessKeyId = sysConfigService.getValue(CFG_AK, "").trim(),
            accessKeySecret = sysConfigService.getValue(CFG_SK, "").trim(),
            bucket = sysConfigService.getValue(CFG_BUCKET, "").trim(),
            urlPrefix = urlPrefix
        )
    }

    private fun getClient(cfg: Config): OSS {
        val fp = "${cfg.endpoint}|${cfg.accessKeyId}|${cfg.accessKeySecret}|${cfg.bucket}"
        val existing = client
        if (existing != null && fp == fingerprint) return existing
        return synchronized(this) {
            val c = client
            if (c != null && fp == fingerprint) {
                c
            } else {
                runCatching { c?.shutdown() }
                val endpointWithScheme = if (cfg.endpoint.contains("://")) cfg.endpoint else "https://${cfg.endpoint}"
                val built = OSSClientBuilder().build(endpointWithScheme, cfg.accessKeyId, cfg.accessKeySecret)
                client = built
                fingerprint = fp
                built
            }
        }
    }

    private fun ensureConfig(): Config {
        val cfg = loadConfig()
        if (!cfg.ready()) {
            throw IllegalStateException("阿里云OSS未配置完整（endpoint/accessKeyId/accessKeySecret/bucket）")
        }
        return cfg
    }

    /**
     * 对象 key 与 sys_config 的 key-prefix 对齐：
     * 历史数据（切换云端前按本地口径写入的裸 md5）没有前缀，读取时补全；已带前缀的不重复拼接。
     */
    private fun resolveObjectKey(key: String): String {
        val clean = key.trim().trimStart('/')
        val prefix = sysConfigService.getValue(CFG_KEY_PREFIX, "")
            .trim().replace('\\', '/').replace(Regex("/+"), "/").trim('/')
        if (prefix.isEmpty() || clean.isEmpty()) return clean
        if (clean == prefix || clean.startsWith("$prefix/")) return clean
        return "$prefix/$clean"
    }

    override fun upload(key: String, input: InputStream, size: Long, contentType: String?): StoredObject {
        val cfg = ensureConfig()
        val oss = getClient(cfg)
        val objectKey = resolveObjectKey(key)
        val metadata = ObjectMetadata()
        if (size >= 0) metadata.contentLength = size
        if (!contentType.isNullOrBlank()) metadata.contentType = contentType
        // 流式上传时若未知长度，OSS SDK 支持流式但可能要求可重置；这里统一缓冲以保证可靠
        val (stream, closeAfter) = if (size < 0) {
            val bytes = input.readAllBytes()
            metadata.contentLength = bytes.size.toLong()
            ByteArrayInputStream(bytes) to true
        } else input to false
        try {
            oss.putObject(cfg.bucket, objectKey, stream, metadata)
        } finally {
            if (closeAfter) stream.close()
        }
        return StoredObject(key = objectKey, url = getUrl(objectKey), size = if (size >= 0) size else 0, contentType = contentType)
    }

    override fun delete(key: String): Boolean {
        val cfg = ensureConfig()
        getClient(cfg).deleteObject(cfg.bucket, resolveObjectKey(key))
        return true
    }

    override fun exists(key: String): Boolean {
        val cfg = ensureConfig()
        return getClient(cfg).doesObjectExist(cfg.bucket, resolveObjectKey(key))
    }

    override fun getUrl(key: String): String {
        val cfg = loadConfig()
        val objectKey = resolveObjectKey(key)
        if (cfg.urlPrefix.isNotBlank()) return "${cfg.urlPrefix}/$objectKey"
        val host = cfg.endpoint.substringAfter("://").trimEnd('/')
        return "https://${cfg.bucket}.$host/$objectKey"
    }

    /**
     * 把本 Bucket 的完整 URL / 自定义域名 URL 归一化为对象 key；
     * 非本存储 URL 原样返回，避免误改外部图片地址。
     */
    override fun toKey(raw: String): String {
        val v = raw.trim()
        if (v.isEmpty()) return v
        if (!v.startsWith("http://", ignoreCase = true) &&
            !v.startsWith("https://", ignoreCase = true)
        ) {
            return v.trimStart('/')
        }
        val cfg = loadConfig()
        val host = cfg.endpoint.substringAfter("://").trimEnd('/')
        val prefixes = mutableListOf<String>()
        if (cfg.urlPrefix.isNotBlank()) prefixes += cfg.urlPrefix
        if (host.isNotBlank()) {
            prefixes += "https://${cfg.bucket}.$host"
            prefixes += "http://${cfg.bucket}.$host"
            if (cfg.bucket.isNotBlank()) {
                prefixes += "https://$host/${cfg.bucket}"
                prefixes += "http://$host/${cfg.bucket}"
            }
        }
        for (prefix in prefixes) {
            if (v.startsWith("$prefix/", ignoreCase = true)) {
                return v.substring(prefix.length + 1)
            }
        }
        return v
    }

    override fun openInputStream(key: String): InputStream {
        val cfg = ensureConfig()
        return getClient(cfg).getObject(cfg.bucket, resolveObjectKey(key)).objectContent
    }

    /** 本存储的完整 URL 统一还原为 key 后重出，补齐历史数据缺失的 key-prefix */
    override fun toDisplayUrl(raw: String): String {
        val v = raw.trim()
        if (v.isEmpty()) return v
        if (!v.startsWith("http://", true) && !v.startsWith("https://", true)) return getUrl(v)
        val key = toKey(v)
        return if (key.startsWith("http://", true) || key.startsWith("https://", true)) v else getUrl(key)
    }

    /**
     * 缩略图走阿里云 OSS 图片处理：
     * resize m_fill 等比覆盖并居中裁切到目标尺寸，质量 90。
     * 外部图片无法套用本存储处理参数，原样返回。
     */
    override fun thumbnailUrl(raw: String, width: Int, height: Int): String {
        val v = raw.trim()
        if (v.isEmpty()) return v
        val key = toKey(v)
        if (key.startsWith("http://", true) || key.startsWith("https://", true)) return v
        val url = getUrl(key)
        val sep = if (url.contains('?')) '&' else '?'
        return "$url${sep}x-oss-process=image/resize,m_fill,w_$width,h_$height/quality,q_90"
    }

    companion object {
        const val CFG_ENDPOINT = "storage.aliyun.endpoint"
        const val CFG_AK = "storage.aliyun.access-key-id"
        const val CFG_SK = "storage.aliyun.access-key-secret"
        const val CFG_BUCKET = "storage.aliyun.bucket-name"
        const val CFG_URL_PREFIX = "storage.aliyun.url-prefix"
        const val CFG_KEY_PREFIX = "storage.aliyun.key-prefix"
    }
}
