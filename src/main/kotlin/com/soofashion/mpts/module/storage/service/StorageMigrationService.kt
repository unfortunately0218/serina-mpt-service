package com.soofashion.mpts.module.storage.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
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
import com.soofashion.mpts.module.storage.dto.MigrationProviderStat
import com.soofashion.mpts.module.storage.dto.StorageMigrationPreview
import com.soofashion.mpts.module.storage.dto.StorageMigrationRequest
import com.soofashion.mpts.module.storage.dto.StorageMigrationStatus
import com.soofashion.mpts.module.storage.entity.FileStorageRecordEntity
import com.soofashion.mpts.module.storage.provider.StorageProvider
import com.soofashion.mpts.module.storage.provider.StorageType
import com.soofashion.mpts.module.system.service.SysConfigService
import com.soofashion.mpts.module.user.dao.SysUserMapper
import com.soofashion.mpts.module.user.entity.SysUserEntity
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import java.nio.file.Files
import java.security.MessageDigest
import java.time.LocalDateTime
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicReference

/**
 * 存储迁移服务
 *
 * 扫描所有业务引用（商品图片 / 头像 / 导入附件 / 导出文件 / 去重记录），
 * 把文件内容复制到目标 Provider，统一命名为 `md5.ext`，再更新数据库引用。
 * 切换 Provider 后可执行本迁移，避免历史文件按新 Provider 解析导致 404。
 *
 * 设计要点：
 * - 先上传、后改库：全部文件上传成功后再更新引用，减少迁移过程中引用不可用；
 * - 默认保留源文件；切换 Provider 仅在全部成功后进行，失败时保留原配置；
 * - 外部链接（非本系统存储）原样保留，不计入迁移。
 */
@Service
class StorageMigrationService(
    private val fileStorageService: FileStorageService,
    private val recordMapper: FileStorageRecordMapper,
    private val productImageMapper: ProductImageMapper,
    private val importTaskMapper: ImportTaskMapper,
    private val exportTaskMapper: ProductExportTaskMapper,
    private val sysUserMapper: SysUserMapper,
    private val qualificationReportMapper: ProductQualificationReportMapper,
    private val qualificationLabelMapper: ProductQualificationLabelMapper,
    private val qualificationFabricMapper: ProductQualificationFabricMapper,
    private val aiChatMessageMapper: AiChatMessageMapper,
    private val objectMapper: ObjectMapper,
    private val sysConfigService: SysConfigService,
    @Qualifier("importTaskExecutor") private val taskExecutor: Executor
) {

    private val log = LoggerFactory.getLogger(StorageMigrationService::class.java)

    private val jobs = ConcurrentHashMap<String, Job>()
    private val latestJobId = AtomicReference<String?>(null)
    private val runningJobId = AtomicReference<String?>(null)

    private enum class RefTable {
        PRODUCT_IMAGE,
        USER_AVATAR,
        IMPORT_TASK,
        EXPORT_TASK,
        QUALIFICATION_REPORT,
        QUALIFICATION_LABEL,
        QUALIFICATION_FABRIC,
        SITE_LOGO,
        AI_ATTACHMENT
    }

    private data class BusinessRef(
        val table: RefTable,
        val id: Long,
        val raw: String,
        val osn: String? = null,
        val msn: String? = null
    )

    private data class FileGroup(
        val provider: StorageType,
        val key: String,
        val refs: MutableList<BusinessRef> = mutableListOf()
    )

    private data class Plan(
        val groups: List<FileGroup>,
        val alreadyTarget: Int,
        val externalRefs: Int
    )

    private data class MigratedFile(
        val source: StorageType,
        val oldKey: String,
        val newKey: String,
        val hash: String,
        val size: Long,
        val contentType: String?,
        val refs: List<BusinessRef>
    )

    /** 源文件在各候选存储中都不存在：跳过而不是计为失败 */
    private class MissingSourceException(message: String) : IllegalStateException(message)

    private class Job(
        val id: String,
        val target: StorageType,
        val deleteSource: Boolean,
        val switchProvider: Boolean
    ) {
        @Volatile var status: String = "RUNNING"
        @Volatile var total: Int = 0
        @Volatile var processed: Int = 0
        @Volatile var migrated: Int = 0
        @Volatile var skipped: Int = 0
        @Volatile var failed: Int = 0
        @Volatile var message: String = "正在扫描文件…"
        @Volatile var switched: Boolean = false
        val startedAt: Long = System.currentTimeMillis()

        @Volatile var finishedAt: Long? = null
        val errors: MutableList<String> = Collections.synchronizedList(mutableListOf())
    }

    // ====================== 对外接口 ======================

    fun preview(request: StorageMigrationRequest): StorageMigrationPreview {
        val target = targetType(request)
        val plan = resolvePlan(resolveSource(request), target)
        val statByProvider = plan.groups.groupBy { it.provider }.map { (type, groups) ->
            MigrationProviderStat(
                provider = type.code,
                label = type.desc,
                files = groups.size,
                refs = groups.sumOf { it.refs.size }
            )
        }.sortedBy { it.provider }

        return StorageMigrationPreview(
            targetProvider = target.code,
            targetLabel = target.desc,
            currentProvider = fileStorageService.currentType().code,
            totalFiles = plan.groups.size,
            totalRefs = plan.groups.sumOf { it.refs.size },
            alreadyTarget = plan.alreadyTarget,
            externalRefs = plan.externalRefs,
            sources = statByProvider
        )
    }

    @Synchronized
    fun start(request: StorageMigrationRequest): StorageMigrationStatus {
        val running = runningJobId.get()
        if (running != null && jobs[running]?.status == "RUNNING") {
            throw IllegalStateException("已有迁移任务正在执行，请等待完成")
        }
        val job = Job(
            id = UUID.randomUUID().toString().replace("-", ""),
            target = targetType(request),
            deleteSource = request.deleteSource,
            switchProvider = request.switchProvider
        )
        jobs[job.id] = job
        latestJobId.set(job.id)
        runningJobId.set(job.id)
        trimJobs()
        taskExecutor.execute { run(job, request) }
        return toStatus(job)
    }

    fun status(id: String): StorageMigrationStatus? = jobs[id]?.let(::toStatus)

    fun latest(): StorageMigrationStatus? = latestJobId.get()?.let { jobs[it] }?.let(::toStatus)

    // ====================== 任务执行 ======================

    private fun run(job: Job, request: StorageMigrationRequest) {
        try {
            val targetProvider = fileStorageService.providerOf(job.target)
            val plan = resolvePlan(resolveSource(request), job.target)
            job.total = plan.groups.size
            job.message = buildString {
                append("待迁移 ${plan.groups.size} 个文件")
                if (plan.alreadyTarget > 0) append("，${plan.alreadyTarget} 条引用已是目标存储")
                if (plan.externalRefs > 0) append("，忽略 ${plan.externalRefs} 条外部链接")
            }

            val migrated = mutableListOf<MigratedFile>()
            for (group in plan.groups) {
                if (group.provider == job.target && ContentHash.isContentKey(group.key)) {
                    job.processed++
                    job.skipped++
                    continue
                }
                job.message = "正在迁移（${job.processed + 1}/${job.total}）：${group.key}"
                try {
                    val result = migrateFile(group, targetProvider, job.target)
                    if (result == null) {
                        job.skipped++
                    } else {
                        migrated += result
                        job.migrated++
                    }
                } catch (e: MissingSourceException) {
                    // 源文件已丢失（如历史清理/换机未同步）：跳过，引用保持原样，不阻断其它文件的迁移
                    job.skipped++
                    addError(job, "${group.provider.code}:${group.key}：源文件不存在，已跳过")
                    log.warn("存储迁移跳过缺失文件 {}/{}", group.provider.code, group.key)
                } catch (e: Exception) {
                    job.failed++
                    addError(job, "${group.provider.code}:${group.key}：${e.message ?: e.javaClass.simpleName}")
                    log.warn("存储迁移文件失败 {}/{}", group.provider.code, group.key, e)
                }
                job.processed++
            }

            // 引用只有在文件全部上传成功、且存储配置会指向目标存储时才改：
            // 否则引用已指向目标存储、配置却仍是旧存储，会导致 404
            val uploadFailures = job.failed
            val targetInEffect = job.switchProvider || job.target == fileStorageService.currentType()
            if (migrated.isNotEmpty() && uploadFailures == 0 && targetInEffect) {
                job.message = "正在更新数据库引用（${migrated.size} 个文件）…"
                applyResults(job, migrated)
            }

            // 全部上传成功才切换，避免失败文件立即不可访问
            if (job.switchProvider && uploadFailures == 0 && job.target != fileStorageService.currentType()) {
                job.message = "正在切换存储供应商…"
                sysConfigService.setValue(FileStorageService.CFG_PROVIDER, job.target.code)
                sysConfigService.refreshCache(FileStorageService.CFG_PROVIDER)
                job.switched = true
            }

            // 源文件仅在引用与配置都指向新存储、且没有失败时清理
            if (job.deleteSource && job.failed == 0 && (job.switched || job.target == fileStorageService.currentType())) {
                job.message = "正在清理源文件…"
                migrated.forEach { file ->
                    if (file.source != job.target || file.oldKey != file.newKey) {
                        runCatching { fileStorageService.providerOf(file.source).delete(file.oldKey) }
                    }
                }
            }

            job.status = "COMPLETED"
            job.message = buildString {
                append("迁移完成：成功 ${job.migrated} 个文件")
                if (job.skipped > 0) append("，跳过 ${job.skipped} 个")
                if (job.failed > 0) append("，失败 ${job.failed} 个（引用未全部更新）")
                if (job.switched) append("，已切换至${job.target.desc}")
                if (job.deleteSource && job.failed == 0 &&
                    (job.switched || job.target == fileStorageService.currentType())
                ) {
                    append("，源文件已清理")
                }
            }
        } catch (e: Exception) {
            log.error("存储迁移任务 {} 执行失败", job.id, e)
            job.status = "FAILED"
            job.message = "迁移失败：${e.message ?: "未知错误"}"
            addError(job, e.message ?: e.javaClass.simpleName)
        } finally {
            job.finishedAt = System.currentTimeMillis()
            runningJobId.compareAndSet(job.id, null)
        }
    }

    private fun migrateFile(
        group: FileGroup,
        targetProvider: StorageProvider,
        target: StorageType
    ): MigratedFile? {
        val records = recordMapper.selectList(
            QueryWrapper<FileStorageRecordEntity>().eq("storage_key", group.key)
        )
        val meta = records.firstOrNull()
        val fileName = meta?.fileName ?: group.key
        val temp = Files.createTempFile("storage-migrate-", ".part")
        try {
            val (actualSource, input) = openSource(group)
            val digest = MessageDigest.getInstance("MD5")
            input.use {
                Files.newOutputStream(temp).use { out ->
                    val buf = ByteArray(BUFFER_SIZE)
                    while (true) {
                        val n = it.read(buf)
                        if (n <= 0) break
                        digest.update(buf, 0, n)
                        out.write(buf, 0, n)
                    }
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            val nameForExt = meta?.fileName?.takeIf { it.isNotBlank() } ?: group.key
            val newKey = fileStorageService.contentKey(hash, nameForExt, target)
            if (newKey == group.key && target == group.provider) return null

            val size = Files.size(temp)
            val contentType = meta?.contentType ?: contentTypeOf(newKey)
            Files.newInputStream(temp).use { input ->
                targetProvider.upload(newKey, input, size, contentType)
            }
            return MigratedFile(
                source = actualSource,
                oldKey = group.key,
                newKey = newKey,
                hash = hash,
                size = size,
                contentType = contentType,
                refs = group.refs
            )
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
    }

    /**
     * 记录表里的 provider 可能已过期（例如曾切换过存储），按记录 provider -> 本地 -> 当前存储
     * 依次尝试打开，提升迁移成功率。
     */
    private fun openSource(group: FileGroup): Pair<StorageType, java.io.InputStream> {
        val candidates = listOf(
            group.provider,
            StorageType.LOCAL,
            fileStorageService.currentType()
        ).distinct()
        for (type in candidates) {
            val stream = runCatching {
                fileStorageService.providerOf(type).openInputStream(group.key)
            }.getOrNull()
            if (stream != null) return type to stream
        }
        throw MissingSourceException("源文件不存在（${group.provider.desc}）")
    }

    private fun applyResults(job: Job, migrated: List<MigratedFile>) {
        for (file in migrated) {
            try {
                file.refs.forEach { updateRef(it, file.newKey, job.target) }
                updateStorageRecord(file, job.target)
            } catch (e: Exception) {
                job.failed++
                addError(job, "更新引用失败 ${file.oldKey}：${e.message ?: e.javaClass.simpleName}")
                log.warn("存储迁移更新引用失败 {}", file.oldKey, e)
            }
        }
    }

    private fun updateRef(ref: BusinessRef, newKey: String, target: StorageType) {
        when (ref.table) {
            RefTable.PRODUCT_IMAGE -> {
                val wrapper = UpdateWrapper<ProductImageEntity>()
                    .eq("id", ref.id)
                    .set("url", newKey)
                // 历史图片可能靠 URL 目录推导货号；改为 md5 key 前先回填 msn，保持分组语义
                if (ref.msn.isNullOrBlank()) {
                    msnFromUrl(ref.osn.orEmpty(), ref.raw)?.let { wrapper.set("msn", it) }
                }
                productImageMapper.update(null, wrapper)
            }
            RefTable.USER_AVATAR -> sysUserMapper.update(
                null,
                UpdateWrapper<SysUserEntity>().eq("id", ref.id).set("avatar", newKey)
            )
            RefTable.IMPORT_TASK -> importTaskMapper.update(
                null,
                UpdateWrapper<ImportTaskEntity>().eq("id", ref.id).set("storage_key", newKey)
            )
            RefTable.EXPORT_TASK -> exportTaskMapper.update(
                null,
                UpdateWrapper<ProductExportTaskEntity>().eq("id", ref.id).set("storage_key", newKey)
            )
            RefTable.QUALIFICATION_REPORT -> qualificationReportMapper.update(
                null,
                UpdateWrapper<ProductQualificationReportEntity>().eq("id", ref.id).set("storage_key", newKey)
            )
            RefTable.QUALIFICATION_LABEL -> qualificationLabelMapper.update(
                null,
                UpdateWrapper<ProductQualificationLabelEntity>().eq("id", ref.id).set("storage_key", newKey)
            )
            RefTable.QUALIFICATION_FABRIC -> qualificationFabricMapper.update(
                null,
                UpdateWrapper<ProductQualificationFabricEntity>().eq("id", ref.id).set("storage_key", newKey)
            )
            RefTable.SITE_LOGO -> {
                sysConfigService.upsertValues(listOf(CFG_SITE_LOGO to newKey))
                sysConfigService.refreshCache(CFG_SITE_LOGO)
            }
            RefTable.AI_ATTACHMENT -> updateAiAttachmentKey(ref.id, ref.raw, newKey, target)
        }
    }

    /** AI 聊天附件以 JSON 数组存在消息行里，只替换匹配的 key（及展示用 url） */
    private fun updateAiAttachmentKey(messageId: Long, oldKey: String, newKey: String, target: StorageType) {
        val message = aiChatMessageMapper.selectById(messageId) ?: return
        val rawAttachments = message.attachments
        if (rawAttachments.isNullOrBlank()) return
        val root = runCatching { objectMapper.readTree(rawAttachments) }.getOrNull() ?: return
        if (!root.isArray) return
        var changed = false
        root.forEach { node ->
            if (node is ObjectNode && node.path("key").asText() == oldKey) {
                node.put("key", newKey)
                node.put("url", fileStorageService.providerOf(target).getUrl(newKey))
                changed = true
            }
        }
        if (!changed) return
        aiChatMessageMapper.update(
            null,
            UpdateWrapper<AiChatMessageEntity>()
                .eq("id", messageId)
                .set("attachments", objectMapper.writeValueAsString(root))
        )
    }

    private fun updateStorageRecord(file: MigratedFile, target: StorageType) {
        val oldRecords = recordMapper.selectList(
            QueryWrapper<FileStorageRecordEntity>().eq("storage_key", file.oldKey)
        )
        val existing = fileStorageService.findRecord(file.hash)
        // 同一 oldKey 的其它历史记录先清理，最终只保留按 hash 唯一的一条
        oldRecords.filter { it.id != existing?.id }.forEach { it.id?.let(recordMapper::deleteById) }

        val meta = oldRecords.firstOrNull() ?: existing
        val entity = FileStorageRecordEntity(
            id = existing?.id,
            fileHash = file.hash,
            fileName = meta?.fileName ?: file.oldKey.substringAfterLast('/'),
            storageKey = file.newKey,
            url = fileStorageService.providerOf(target).getUrl(file.newKey),
            fileSize = file.size,
            provider = target.code,
            contentType = file.contentType ?: meta?.contentType,
            bizType = meta?.bizType,
            createTime = existing?.createTime ?: LocalDateTime.now(),
            creator = meta?.creator ?: "migration"
        )
        if (existing == null) recordMapper.insert(entity) else recordMapper.updateById(entity)
    }

    // ====================== 扫描 / 引用识别 ======================

    private fun resolvePlan(sourceOverride: StorageType?, target: StorageType): Plan {
        val refs = collectRefs()
        val records = recordMapper.selectList(null)
        val recordByKey = records
            .filter { it.storageKey.isNotBlank() }
            .associateBy { it.storageKey.trim() }
        val current = fileStorageService.currentType()

        val groups = LinkedHashMap<Pair<StorageType, String>, FileGroup>()
        var external = 0
        var already = 0

        for (ref in refs) {
            val resolved = resolveRef(ref.raw, sourceOverride, recordByKey, current)
            if (resolved == null) {
                external++
                continue
            }
            val (provider, key) = resolved
            if (key.isBlank()) {
                external++
                continue
            }
            if (provider == target && ContentHash.isContentKey(key)) {
                already++
                continue
            }
            groups.getOrPut(provider to key) { FileGroup(provider, key) }.refs += ref
        }

        // 去重表中无业务引用的文件不参与迁移：它们不影响页面访问，
        // 秒传命中时会由 resolveInstant 按需从旧 Provider 惰性迁移。
        return Plan(groups.values.toList(), already, external)
    }

    private fun collectRefs(): List<BusinessRef> {
        val refs = mutableListOf<BusinessRef>()
        productImageMapper.selectList(null).forEach { image ->
            val raw = image.url.trim()
            image.id?.let {
                if (raw.isNotEmpty()) refs += BusinessRef(RefTable.PRODUCT_IMAGE, it, raw, image.osn, image.msn)
            }
        }
        sysUserMapper.selectList(null).forEach { user ->
            val raw = user.avatar?.trim().orEmpty()
            user.id?.let { if (raw.isNotEmpty()) refs += BusinessRef(RefTable.USER_AVATAR, it, raw) }
        }
        importTaskMapper.selectList(null).forEach { task ->
            val raw = task.storageKey.trim()
            task.id?.let { if (raw.isNotEmpty()) refs += BusinessRef(RefTable.IMPORT_TASK, it, raw) }
        }
        exportTaskMapper.selectList(null).forEach { task ->
            val raw = task.storageKey?.trim().orEmpty()
            task.id?.let { if (raw.isNotEmpty()) refs += BusinessRef(RefTable.EXPORT_TASK, it, raw) }
        }
        qualificationReportMapper.selectList(null).forEach { row ->
            val raw = row.storageKey.trim()
            row.id?.let { if (raw.isNotEmpty()) refs += BusinessRef(RefTable.QUALIFICATION_REPORT, it, raw) }
        }
        qualificationLabelMapper.selectList(null).forEach { row ->
            val raw = row.storageKey.trim()
            row.id?.let { if (raw.isNotEmpty()) refs += BusinessRef(RefTable.QUALIFICATION_LABEL, it, raw) }
        }
        qualificationFabricMapper.selectList(null).forEach { row ->
            val raw = row.storageKey.trim()
            row.id?.let { if (raw.isNotEmpty()) refs += BusinessRef(RefTable.QUALIFICATION_FABRIC, it, raw) }
        }
        val logo = sysConfigService.getValue(CFG_SITE_LOGO, "").trim()
        if (logo.isNotEmpty()) refs += BusinessRef(RefTable.SITE_LOGO, SITE_LOGO_REF_ID, logo)
        aiChatMessageMapper.selectList(
            QueryWrapper<AiChatMessageEntity>()
                .isNotNull("attachments")
                .ne("attachments", "")
        ).forEach { message ->
            val messageId = message.id ?: return@forEach
            parseAttachmentKeys(message.attachments).forEach { key ->
                refs += BusinessRef(RefTable.AI_ATTACHMENT, messageId, key)
            }
        }
        return refs
    }

    /** 提取消息 attachments JSON 中的文件 key */
    private fun parseAttachmentKeys(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val root = runCatching { objectMapper.readTree(raw) }.getOrNull() ?: return emptyList()
        if (!root.isArray) return emptyList()
        return root.mapNotNull { node ->
            node.path("key").asText().trim().takeIf { it.isNotEmpty() }
        }
    }

    private fun resolveRef(
        raw: String,
        sourceOverride: StorageType?,
        recordByKey: Map<String, FileStorageRecordEntity>,
        current: StorageType
    ): Pair<StorageType, String>? {
        val value = raw.trim()
        if (value.isEmpty()) return null
        if (value.startsWith("http://", ignoreCase = true) ||
            value.startsWith("https://", ignoreCase = true)
        ) {
            return matchProviderUrl(value)
        }

        // 历史相对站点路径 /uploads/...
        val localKey = runCatching {
            fileStorageService.providerOf(StorageType.LOCAL).toKey(value)
        }.getOrDefault(value)
        if (localKey != value) return StorageType.LOCAL to localKey
        if (value.startsWith("/")) return StorageType.LOCAL to value.trimStart('/')

        val key = value.trimStart('/')
        sourceOverride?.let { return it to key }
        recordByKey[key]?.let { return StorageType.of(it.provider) to key }
        if (runCatching { fileStorageService.providerOf(StorageType.LOCAL).exists(key) }
                .getOrDefault(false)
        ) {
            return StorageType.LOCAL to key
        }
        if (runCatching { fileStorageService.providerOf(current).exists(key) }.getOrDefault(false)) {
            return current to key
        }
        // 无法探测时交给迁移阶段报告缺失，避免预览阶段大量云端请求
        return current to key
    }

    private fun matchProviderUrl(url: String): Pair<StorageType, String>? {
        for (type in PROVIDER_ORDER) {
            val key = runCatching { fileStorageService.providerOf(type).toKey(url) }
                .getOrNull()
            if (!key.isNullOrBlank() && key != url) return type to key
        }
        return null
    }

    private fun msnFromUrl(osn: String, raw: String): String? {
        if (osn.isBlank()) return null
        var segs = (FULL_URL_PREFIX.find(raw)?.groupValues?.get(1) ?: raw)
            .split('/', '\\')
            .filter { it.isNotBlank() }
        if (segs.firstOrNull() == "uploads") segs = segs.drop(1)
        val osnIdx = segs.indexOf(osn)
        if (osnIdx < 0) return null
        val after = segs.drop(osnIdx + 1)
        return if (after.size >= 2) after[0] else null
    }

    // ====================== 工具 ======================

    private fun resolveSource(request: StorageMigrationRequest): StorageType? =
        resolveType(request.sourceProvider)

    private fun targetType(request: StorageMigrationRequest): StorageType =
        resolveType(request.targetProvider) ?: fileStorageService.currentType()

    private fun resolveType(code: String?): StorageType? {
        val value = code?.trim()?.lowercase().orEmpty()
        if (value.isEmpty() || value == "auto") return null
        return StorageType.entries.firstOrNull { it.code == value }
            ?: throw IllegalArgumentException("不支持的存储类型：$code")
    }

    private fun toStatus(job: Job): StorageMigrationStatus {
        val current = fileStorageService.currentType()
        val percent = when {
            job.status == "COMPLETED" -> 100
            job.total <= 0 -> if (job.status == "FAILED") 0 else 100
            else -> (job.processed * 100 / job.total).coerceIn(0, 99)
        }
        return StorageMigrationStatus(
            id = job.id,
            status = job.status,
            targetProvider = job.target.code,
            targetLabel = job.target.desc,
            currentProvider = if (job.switched) job.target.code else current.code,
            percent = percent,
            total = job.total,
            processed = job.processed,
            migrated = job.migrated,
            skipped = job.skipped,
            failed = job.failed,
            message = job.message,
            switched = job.switched,
            startedAt = job.startedAt,
            finishedAt = job.finishedAt,
            errors = job.errors.toList().takeLast(ERROR_LIMIT)
        )
    }

    private fun addError(job: Job, message: String) {
        if (job.errors.size < ERROR_LIMIT) job.errors += message
    }

    private fun trimJobs() {
        if (jobs.size <= JOB_KEEP) return
        jobs.entries
            .filter { it.value.status != "RUNNING" }
            .sortedBy { it.value.startedAt }
            .take(jobs.size - JOB_KEEP)
            .forEach { jobs.remove(it.key) }
    }

    private fun contentTypeOf(key: String): String? = when (ContentHash.extOf(key)) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "zip" -> "application/zip"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "xls" -> "application/vnd.ms-excel"
        "pdf" -> "application/pdf"
        else -> null
    }

    companion object {
        private const val BUFFER_SIZE = 64 * 1024
        private const val ERROR_LIMIT = 200
        private const val JOB_KEEP = 12
        private const val CFG_SITE_LOGO = "site.logo"
        /** 站点 Logo 是单值配置，用固定占位 id 参与引用分组 */
        private const val SITE_LOGO_REF_ID = 0L
        private val PROVIDER_ORDER = listOf(
            StorageType.LOCAL,
            StorageType.ALIYUN,
            StorageType.TENCENT
        )
        private val FULL_URL_PREFIX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://[^/\\\\]*(.*)$")
    }
}
