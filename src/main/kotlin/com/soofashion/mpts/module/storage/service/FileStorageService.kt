package com.soofashion.mpts.module.storage.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.ai.dao.AiChatMessageMapper
import com.soofashion.mpts.module.ai.entity.AiChatMessageEntity
import com.soofashion.mpts.module.product.dao.ImportTaskMapper
import com.soofashion.mpts.module.product.dao.ProductExportTaskMapper
import com.soofashion.mpts.module.product.dao.ProductImageMapper
import com.soofashion.mpts.module.product.dao.ProductQualificationFabricMapper
import com.soofashion.mpts.module.product.dao.ProductQualificationLabelMapper
import com.soofashion.mpts.module.product.dao.ProductQualificationReportMapper
import com.soofashion.mpts.module.product.entity.ImportTaskEntity
import com.soofashion.mpts.module.product.entity.ProductExportTaskEntity
import com.soofashion.mpts.module.product.entity.ProductImageEntity
import com.soofashion.mpts.module.product.entity.ProductQualificationFabricEntity
import com.soofashion.mpts.module.product.entity.ProductQualificationLabelEntity
import com.soofashion.mpts.module.product.entity.ProductQualificationReportEntity
import com.soofashion.mpts.module.storage.dao.FileStorageRecordMapper
import com.soofashion.mpts.module.storage.entity.FileStorageRecordEntity
import com.soofashion.mpts.module.storage.provider.AliyunOssStorageProvider
import com.soofashion.mpts.module.storage.provider.LocalStorageProvider
import com.soofashion.mpts.module.storage.provider.StorageProvider
import com.soofashion.mpts.module.storage.provider.StorageType
import com.soofashion.mpts.module.storage.provider.StoredObject
import com.soofashion.mpts.module.storage.provider.TencentCosStorageProvider
import com.soofashion.mpts.module.system.service.SysConfigService
import com.soofashion.mpts.module.user.dao.SysUserMapper
import com.soofashion.mpts.module.user.entity.SysUserEntity
import org.springframework.stereotype.Service
import java.io.InputStream
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.LocalDateTime

/**
 * 文件存储统一入口（路由）
 *
 * 业务方只依赖本服务，不直接接触具体 Provider：
 * - 根据 sys_config `storage.provider` 选择当前 Provider（默认本地）。
 * - 提供内容 hash 的秒传解析（含跨 Provider 惰性迁移）。
 */
@Service
class FileStorageService(
    private val localProvider: LocalStorageProvider,
    private val aliyunProvider: AliyunOssStorageProvider,
    private val tencentProvider: TencentCosStorageProvider,
    private val recordMapper: FileStorageRecordMapper,
    private val productImageMapper: ProductImageMapper,
    private val importTaskMapper: ImportTaskMapper,
    private val exportTaskMapper: ProductExportTaskMapper,
    private val sysUserMapper: SysUserMapper,
    private val qualificationReportMapper: ProductQualificationReportMapper,
    private val qualificationLabelMapper: ProductQualificationLabelMapper,
    private val qualificationFabricMapper: ProductQualificationFabricMapper,
    private val aiChatMessageMapper: AiChatMessageMapper,
    private val sysConfigService: SysConfigService
) {

    fun currentType(): StorageType =
        StorageType.of(sysConfigService.getValue(CFG_PROVIDER, StorageType.LOCAL.code))

    fun provider(): StorageProvider = providerOf(currentType())

    fun providerOf(type: StorageType): StorageProvider = when (type) {
        StorageType.LOCAL -> localProvider
        StorageType.ALIYUN -> aliyunProvider
        StorageType.TENCENT -> tencentProvider
    }

    /**
     * 云端对象前缀：新上传文件保存为 `prefix/md5.ext`，
     * 前缀会写进数据库引用，因此修改后历史文件仍按原 key 访问，不受影响。
     */
    fun contentKey(hash: String, fileName: String?, type: StorageType = currentType()): String {
        val key = ContentHash.key(hash, fileName)
        val prefix = keyPrefixOf(type)
        return if (prefix.isEmpty()) key else "$prefix/$key"
    }

    fun contentKeyOf(bytes: ByteArray, fileName: String?, type: StorageType = currentType()): String =
        contentKey(ContentHash.md5(bytes), fileName, type)

    fun keyPrefixOf(type: StorageType): String = when (type) {
        StorageType.ALIYUN ->
            normalizePrefix(sysConfigService.getValue(AliyunOssStorageProvider.CFG_KEY_PREFIX, ""))
        StorageType.TENCENT ->
            normalizePrefix(sysConfigService.getValue(TencentCosStorageProvider.CFG_KEY_PREFIX, ""))
        StorageType.LOCAL -> ""
    }

    private fun normalizePrefix(raw: String): String {
        val value = raw.trim().replace('\\', '/').replace(Regex("/+"), "/").trim('/')
        if (value.isEmpty()) return ""
        require(!value.contains("..") && !value.contains("://")) { "存储前缀不合法：$raw" }
        return value
    }

    // ====================== 基础读写（委托当前 Provider） ======================

    fun store(key: String, input: InputStream, size: Long = -1, contentType: String? = null): StoredObject =
        provider().upload(key, input, size, contentType)

    fun store(key: String, bytes: ByteArray, contentType: String? = null): StoredObject =
        provider().upload(key, bytes, contentType)

    fun delete(key: String): Boolean = provider().delete(key)

    /**
     * 删除文件前先检查业务引用。
     *
     * key 为内容 MD5 后相同图片可能被多个商品复用；仅当没有任何业务表引用时才真正删除，
     * 并同步清理去重索引 file_storage_record。
     */
    fun deleteIfUnused(raw: String) {
        val key = normalizeKey(raw)
        if (key.isBlank()) return
        val used = productImageMapper.selectCount(
            QueryWrapper<ProductImageEntity>().eq("url", key)
        ) > 0 || sysUserMapper.selectCount(
            QueryWrapper<SysUserEntity>().eq("avatar", key)
        ) > 0 || importTaskMapper.selectCount(
            QueryWrapper<ImportTaskEntity>().eq("storage_key", key)
        ) > 0 || exportTaskMapper.selectCount(
            QueryWrapper<ProductExportTaskEntity>().eq("storage_key", key)
        ) > 0 || qualificationReportMapper.selectCount(
            QueryWrapper<ProductQualificationReportEntity>().eq("storage_key", key)
        ) > 0 || qualificationLabelMapper.selectCount(
            QueryWrapper<ProductQualificationLabelEntity>().eq("storage_key", key)
        ) > 0 || qualificationFabricMapper.selectCount(
            QueryWrapper<ProductQualificationFabricEntity>().eq("storage_key", key)
        ) > 0 || sysConfigService.getValue(CFG_SITE_LOGO, "").trim() == key ||
            aiChatMessageMapper.selectCount(
                QueryWrapper<AiChatMessageEntity>().like("attachments", "%\"key\":\"$key\"%")
            ) > 0
        if (used) return
        recordMapper.delete(QueryWrapper<FileStorageRecordEntity>().eq("storage_key", key))
        runCatching { delete(key) }
    }

    fun exists(key: String): Boolean = provider().exists(key)

    fun getUrl(key: String): String = provider().getUrl(key)

    fun open(key: String): InputStream = provider().openInputStream(key)

    /**
     * 流式复制存储对象到本地临时文件，供大文件解析使用（如 POI 事件模型）。
     * 调用方负责删除返回的临时文件。
     */
    fun toTempFile(key: String, suffix: String = ".tmp"): java.nio.file.Path {
        val temp = java.nio.file.Files.createTempFile("mpts-storage-", suffix)
        try {
            open(key).use { input ->
                java.nio.file.Files.newOutputStream(temp).use { output -> input.copyTo(output) }
            }
            return temp
        } catch (e: Exception) {
            runCatching { java.nio.file.Files.deleteIfExists(temp) }
            throw e
        }
    }

    /** 写库前：把"URL 或 key"归一化为存储 key */
    fun normalizeKey(raw: String): String = provider().toKey(raw)

    /** 读取时：把"key 或 URL"解析为可访问 URL（绝对 URL 原样返回） */
    fun resolveUrl(raw: String?): String? = raw?.let { provider().toDisplayUrl(it) }

    /** 批量解析：Provider 只取一次，避免逐条查询配置 */
    fun resolveUrls(raws: Collection<String>): List<String> {
        if (raws.isEmpty()) return emptyList()
        val provider = provider()
        return raws.map { provider.toDisplayUrl(it) }
    }

    /** 缩略图地址：云端走官方图片处理，本地/外链回落后端压缩接口 */
    fun thumbnailUrl(raw: String?, width: Int, height: Int): String? =
        raw?.let { externalThumbFallback(provider().thumbnailUrl(it, width, height), it, width, height) }

    fun thumbnailUrls(raws: Collection<String>, width: Int, height: Int): List<String> {
        if (raws.isEmpty()) return emptyList()
        val provider = provider()
        return raws.map {
            externalThumbFallback(provider.thumbnailUrl(it, width, height), it, width, height)
        }
    }

    /**
     * 外链图片（如唯品会 vpimg CDN）没有官方图片处理参数，原样返回会让列表加载大图。
     * 这里改走后端压缩接口，浏览器只拿目标尺寸的小图。
     */
    private fun externalThumbFallback(result: String, raw: String, width: Int, height: Int): String {
        val value = raw.trim()
        if (!value.startsWith("http://", true) && !value.startsWith("https://", true)) return result
        if (result.trim() != value) return result
        val encoded = URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")
        return "$EXTERNAL_THUMB_PATH?url=$encoded&width=$width&height=$height"
    }

    // ====================== 秒传 / 去重 ======================

    /**
     * 基于整文件 hash 尝试秒传：
     * 1. 当前 Provider 已存在该内容 -> 直接返回；
     * 2. 其它 Provider 有记录且可读 -> 惰性迁移到当前 Provider 后返回；
     * 3. 都不满足 -> 返回 null（需要走分片上传）。
     */
    fun resolveInstant(hash: String): StoredObject? {
        val record = findRecord(hash) ?: return null
        val current = currentType()

        // 1. 当前 provider 物理存在
        if (record.provider == current.code && exists(record.storageKey)) {
            return StoredObject(record.storageKey, getUrl(record.storageKey), record.fileSize, record.contentType)
        }

        // 2. 从记录所属的旧 provider 迁移内容到当前 provider（key 保持一致）
        val migrated = runCatching {
            val oldProvider = providerOf(StorageType.of(record.provider))
            oldProvider.openInputStream(record.storageKey).use { input ->
                provider().upload(record.storageKey, input, record.fileSize, record.contentType)
            }
        }.getOrNull() ?: return null

        upsertRecord(
            hash = hash,
            fileName = record.fileName,
            stored = migrated,
            bizType = record.bizType,
            creator = record.creator ?: "system"
        )
        return migrated
    }

    fun findRecord(hash: String): FileStorageRecordEntity? =
        recordMapper.selectOne(QueryWrapper<FileStorageRecordEntity>().eq("file_hash", hash))

    /** 按 hash upsert 存储记录 */
    fun upsertRecord(
        hash: String,
        fileName: String?,
        stored: StoredObject,
        bizType: String?,
        creator: String,
        providerType: StorageType = currentType()
    ): FileStorageRecordEntity {
        val existing = findRecord(hash)
        val entity = FileStorageRecordEntity(
            id = existing?.id,
            fileHash = hash,
            fileName = fileName,
            storageKey = stored.key,
            url = stored.url,
            fileSize = if (stored.size > 0) stored.size else existing?.fileSize ?: 0,
            provider = providerType.code,
            contentType = stored.contentType ?: existing?.contentType,
            bizType = bizType ?: existing?.bizType,
            createTime = existing?.createTime ?: LocalDateTime.now(),
            creator = creator
        )
        if (existing == null) recordMapper.insert(entity) else recordMapper.updateById(entity)
        return entity
    }

    companion object {
        const val CFG_PROVIDER = "storage.provider"
        private const val CFG_SITE_LOGO = "site.logo"

        /** 外链图片压缩接口（见 ProductImageThumbnailController） */
        private const val EXTERNAL_THUMB_PATH = "/uploads/thumb"
    }
}
