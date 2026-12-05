package com.soofashion.mpts.module.storage.provider

import com.qcloud.cos.COSClient
import com.qcloud.cos.ClientConfig
import com.qcloud.cos.auth.BasicCOSCredentials
import com.qcloud.cos.model.ObjectMetadata
import com.qcloud.cos.model.PutObjectRequest
import com.qcloud.cos.region.Region
import com.soofashion.mpts.module.system.service.SysConfigService
import org.springframework.stereotype.Component
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * 腾讯云 COS 存储 Provider
 *
 * sys_config：
 * - storage.tencent.secret-id   SecretId
 * - storage.tencent.secret-key  SecretKey
 * - storage.tencent.region      地域（如 ap-guangzhou）
 * - storage.tencent.bucket-name Bucket（含 APPID，如 mybucket-1250000000）
 * - storage.tencent.url-prefix  自定义域名/CDN 前缀（可选，为空用默认公有域名）
 * - storage.tencent.key-prefix  对象前缀（可选，新文件存为 prefix/md5.ext，由 FileStorageService 拼接）
 */
@Component
class TencentCosStorageProvider(
    private val sysConfigService: SysConfigService
) : StorageProvider {

    @Volatile
    private var client: COSClient? = null

    @Volatile
    private var fingerprint: String = ""

    override fun type(): StorageType = StorageType.TENCENT

    private data class Config(
        val secretId: String,
        val secretKey: String,
        val region: String,
        val bucket: String,
        val urlPrefix: String
    ) {
        fun ready() = secretId.isNotBlank() && secretKey.isNotBlank()
            && region.isNotBlank() && bucket.isNotBlank()
    }

    private fun loadConfig(): Config = Config(
        secretId = sysConfigService.getValue(CFG_SID, "").trim(),
        secretKey = sysConfigService.getValue(CFG_SKEY, "").trim(),
        region = sysConfigService.getValue(CFG_REGION, "").trim(),
        bucket = sysConfigService.getValue(CFG_BUCKET, "").trim(),
        urlPrefix = sysConfigService.getValue(CFG_URL_PREFIX, "").trim().trimEnd('/')
    )

    private fun getClient(cfg: Config): COSClient {
        val fp = "${cfg.secretId}|${cfg.secretKey}|${cfg.region}|${cfg.bucket}"
        val existing = client
        if (existing != null && fp == fingerprint) return existing
        return synchronized(this) {
            val c = client
            if (c != null && fp == fingerprint) {
                c
            } else {
                runCatching { c?.shutdown() }
                val credentials = BasicCOSCredentials(cfg.secretId, cfg.secretKey)
                val clientConfig = ClientConfig(Region(cfg.region))
                val built = COSClient(credentials, clientConfig)
                client = built
                fingerprint = fp
                built
            }
        }
    }

    private fun ensureConfig(): Config {
        val cfg = loadConfig()
        if (!cfg.ready()) {
            throw IllegalStateException("腾讯云COS未配置完整（secretId/secretKey/region/bucket）")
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
        val cos = getClient(cfg)
        val objectKey = resolveObjectKey(key)
        val metadata = ObjectMetadata()
        if (!contentType.isNullOrBlank()) metadata.contentType = contentType
        val (stream, closeAfter) = if (size < 0) {
            val bytes = input.readAllBytes()
            metadata.contentLength = bytes.size.toLong()
            ByteArrayInputStream(bytes) to true
        } else {
            metadata.contentLength = size
            input to false
        }
        try {
            cos.putObject(PutObjectRequest(cfg.bucket, objectKey, stream, metadata))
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
        return "https://${cfg.bucket}.cos.${cfg.region}.myqcloud.com/$objectKey"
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
        val prefixes = mutableListOf<String>()
        if (cfg.urlPrefix.isNotBlank()) prefixes += cfg.urlPrefix
        if (cfg.bucket.isNotBlank() && cfg.region.isNotBlank()) {
            prefixes += "https://${cfg.bucket}.cos.${cfg.region}.myqcloud.com"
            prefixes += "http://${cfg.bucket}.cos.${cfg.region}.myqcloud.com"
            prefixes += "https://cos.${cfg.region}.myqcloud.com/${cfg.bucket}"
            prefixes += "http://cos.${cfg.region}.myqcloud.com/${cfg.bucket}"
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
     * 缩略图走腾讯云数据万象（CI）官方处理：
     * thumbnail 先等比缩放到盖住目标框，再居中裁切，质量 90。
     * 外部图片无法套用本存储处理参数，原样返回。
     */
    override fun thumbnailUrl(raw: String, width: Int, height: Int): String {
        val v = raw.trim()
        if (v.isEmpty()) return v
        val key = toKey(v)
        if (key.startsWith("http://", true) || key.startsWith("https://", true)) return v
        val url = getUrl(key)
        val sep = if (url.contains('?')) '&' else '?'
        return "$url${sep}imageMogr2/thumbnail/!${width}x${height}r/crop/${width}x${height}/gravity/center/quality/90"
    }

    companion object {
        const val CFG_SID = "storage.tencent.secret-id"
        const val CFG_SKEY = "storage.tencent.secret-key"
        const val CFG_REGION = "storage.tencent.region"
        const val CFG_BUCKET = "storage.tencent.bucket-name"
        const val CFG_URL_PREFIX = "storage.tencent.url-prefix"
        const val CFG_KEY_PREFIX = "storage.tencent.key-prefix"
    }
}
