package com.soofashion.mpts.module.storage.service

import com.soofashion.mpts.module.storage.dto.ChunkUploadResponse
import com.soofashion.mpts.module.storage.dto.UploadCompleteResponse
import com.soofashion.mpts.module.storage.dto.UploadInitRequest
import com.soofashion.mpts.module.storage.dto.UploadInitResponse
import com.soofashion.mpts.module.storage.provider.StoredObject
import com.soofashion.mpts.module.system.service.SysConfigService
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Service
import org.springframework.web.multipart.MultipartFile
import tools.jackson.databind.ObjectMapper
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.security.MessageDigest
import java.time.Duration
import java.util.UUID

/**
 * 分片上传会话
 *
 * 以 JSON 字符串存入 Redis（不使用 JDK 序列化），
 * 避免 devtools 多 RestartClassLoader 导致的反序列化类不一致问题，
 * 同时天然跨版本、可读。
 */
data class UploadSession(
    val uploadId: String,
    val hash: String,
    val fileName: String,
    val fileSize: Long,
    val chunkSize: Long,
    val totalChunks: Int,
    val bizType: String?,
    val contentType: String?,
    val uploaded: MutableSet<Int> = mutableSetOf(),
    val createTime: Long = System.currentTimeMillis()
)

/**
 * 分片上传服务
 *
 * 流程：
 * 1. init     ：先按整文件 hash 做秒传；未命中则创建/恢复会话，返回已上传分片（断点续传）。
 * 2. chunk    ：分片数据落临时目录，校验大小/分片hash，幂等记录。
 * 3. complete ：校验分片齐全 -> 合并并复核整文件 hash -> 经 FileStorageService 落地 -> 记录去重表。
 * 4. abort    ：清理会话与临时分片。
 */
@Service
class ChunkUploadService(
    private val fileStorageService: FileStorageService,
    private val sysConfigService: SysConfigService,
    private val stringRedis: StringRedisTemplate,
    private val objectMapper: ObjectMapper
) {

    // ====================== init ======================

    fun init(req: UploadInitRequest): UploadInitResponse {
        validateInit(req)
        val totalChunks = ceilDiv(req.fileSize, req.chunkSize).toInt()

        // 1. 秒传（含跨 provider 迁移）
        fileStorageService.resolveInstant(req.hash)?.let { stored ->
            return UploadInitResponse(
                instant = true,
                url = stored.url,
                key = stored.key,
                fileName = req.fileName,
                fileSize = req.fileSize,
                chunkSize = req.chunkSize,
                totalChunks = totalChunks
            )
        }

        // 2. 断点续传：同一文件 hash 可能已有会话（前端刷新/重开）
        val existing = findSessionByHash(req.hash)
        val session = if (existing != null && existing.totalChunks == totalChunks) {
            existing
        } else {
            if (existing != null) cleanupSession(existing) // 分片参数变了，旧会话作废
            UploadSession(
                uploadId = UUID.randomUUID().toString().replace("-", ""),
                hash = req.hash,
                fileName = req.fileName,
                fileSize = req.fileSize,
                chunkSize = req.chunkSize,
                totalChunks = totalChunks,
                bizType = req.bizType,
                contentType = req.contentType
            )
        }

        // 以磁盘实际存在的分片为准恢复进度（避免 Redis 与磁盘不一致）
        val onDisk = listChunksOnDisk(session.uploadId)
        session.uploaded.clear()
        session.uploaded.addAll(onDisk)
        saveSession(session)

        return UploadInitResponse(
            instant = false,
            uploadId = session.uploadId,
            fileName = req.fileName,
            fileSize = req.fileSize,
            chunkSize = req.chunkSize,
            totalChunks = totalChunks,
            uploadedChunks = session.uploaded.sorted()
        )
    }

    // ====================== chunk ======================

    fun uploadChunk(uploadId: String, index: Int, chunkHash: String?, file: MultipartFile): ChunkUploadResponse {
        val session = requireSession(uploadId)
        require(index in 0 until session.totalChunks) {
            "分片序号非法：$index（应在 0..${session.totalChunks - 1}）"
        }

        val target = chunkFile(session.uploadId, index)

        // 幂等：分片已存在且磁盘文件大小正确，直接返回（断点/重试不重复写）
        val expectedSize = expectedChunkSize(session, index)
        if (session.uploaded.contains(index) && Files.exists(target)
            && Files.size(target) == expectedSize
        ) {
            return ChunkUploadResponse(uploadId, index, session.uploaded.sorted(),
                session.uploaded.size == session.totalChunks)
        }

        val bytes = file.bytes
        require(bytes.size.toLong() == expectedSize) {
            "分片 $index 大小不正确：期望 $expectedSize，实际 ${bytes.size}"
        }
        if (!chunkHash.isNullOrBlank()) {
            val actual = md5Hex(bytes)
            require(actual.equals(chunkHash.trim(), ignoreCase = true)) {
                "分片 $index hash 校验失败（可能传输损坏）"
            }
        }

        Files.createDirectories(target.parent)
        val tmp = target.resolveSibling("$index.tmp")
        Files.write(tmp, bytes)
        Files.move(tmp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING)

        session.uploaded.add(index)
        saveSession(session)

        return ChunkUploadResponse(
            uploadId = uploadId,
            index = index,
            uploadedChunks = session.uploaded.sorted(),
            finished = session.uploaded.size == session.totalChunks
        )
    }

    // ====================== complete ======================

    fun complete(uploadId: String, creator: String): UploadCompleteResponse {
        val session = requireSession(uploadId)

        // 1. 以磁盘为准校验分片齐全
        val onDisk = listChunksOnDisk(uploadId).sorted()
        require(onDisk.size == session.totalChunks &&
            onDisk == (0 until session.totalChunks).toList()
        ) {
            "分片不齐全，无法合并：已传 ${onDisk.size}/${session.totalChunks}，缺失 " +
                ((0 until session.totalChunks).toSet() - onDisk.toSet()).sorted()
        }

        // 2. 合并到临时完整文件，同时计算整文件 MD5
        val mergeDir = Paths.get(tempDir(), "merge").toAbsolutePath().normalize()
        Files.createDirectories(mergeDir)
        val merged = mergeDir.resolve("$uploadId.part")
        val digest = MessageDigest.getInstance("MD5")
        Files.newOutputStream(merged).use { out ->
            for (i in 0 until session.totalChunks) {
                val chunk = chunkFile(uploadId, i)
                Files.newInputStream(chunk).use { input ->
                    val buf = ByteArray(BUFFER_SIZE)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        digest.update(buf, 0, n)
                        out.write(buf, 0, n)
                    }
                }
            }
        }
        val actualHash = digest.digest().toHex()
        require(actualHash.equals(session.hash, ignoreCase = true)) {
            "整文件 hash 校验失败：前端 ${session.hash}，实际 $actualHash（文件内容不一致）"
        }
        require(Files.size(merged) == session.fileSize) {
            "合并后文件大小与声明不一致：${Files.size(merged)} != ${session.fileSize}"
        }

        // 3. 生成最终存储 key 并落地
        val key = buildFinalKey(session)
        val stored: StoredObject = Files.newInputStream(merged).use { input ->
            fileStorageService.store(key, input, session.fileSize, session.contentType)
        }

        // 4. 记录去重表
        fileStorageService.upsertRecord(
            hash = session.hash,
            fileName = session.fileName,
            stored = stored,
            bizType = session.bizType,
            creator = creator
        )

        // 5. 清理
        cleanupSession(session)
        Files.deleteIfExists(merged)

        return UploadCompleteResponse(
            key = stored.key,
            url = stored.url,
            hash = session.hash,
            fileName = session.fileName,
            fileSize = session.fileSize,
            provider = fileStorageService.currentType().code,
            contentType = session.contentType
        )
    }

    // ====================== abort / status ======================

    fun abort(uploadId: String) {
        val session = requireSession(uploadId)
        cleanupSession(session)
    }

    fun status(uploadId: String): UploadInitResponse {
        val session = requireSession(uploadId)
        val onDisk = listChunksOnDisk(uploadId)
        session.uploaded.clear()
        session.uploaded.addAll(onDisk)
        saveSession(session)
        return UploadInitResponse(
            instant = false,
            uploadId = session.uploadId,
            fileName = session.fileName,
            fileSize = session.fileSize,
            chunkSize = session.chunkSize,
            totalChunks = session.totalChunks,
            uploadedChunks = session.uploaded.sorted()
        )
    }

    // ====================== 内部工具 ======================

    private fun validateInit(req: UploadInitRequest) {
        require(req.hash.isNotBlank()) { "文件hash不能为空" }
        require(req.fileName.isNotBlank()) { "文件名不能为空" }
        require(req.fileSize >= 0) { "文件大小非法" }
        require(req.chunkSize > 0) { "分片大小必须大于0" }
        require(req.chunkSize <= MAX_CHUNK_SIZE) { "单片大小超过上限 50MB" }
    }

    private fun expectedChunkSize(session: UploadSession, index: Int): Long {
        return if (index == session.totalChunks - 1)
            session.fileSize - (session.totalChunks - 1) * session.chunkSize
        else session.chunkSize
    }

    /**
     * 最终存储 key：内容 MD5 + 原扩展名（`md5.ext`），
     * 云端存储配置了对象前缀时形如 `prefix/md5.ext`；
     * bizType 仅作为记录元数据，便于追溯。
     */
    private fun buildFinalKey(session: UploadSession): String =
        fileStorageService.contentKey(session.hash, session.fileName)

    private fun tempDir(): String =
        sysConfigService.getValue(CFG_TEMP_DIR, DEFAULT_TEMP_DIR)

    private fun chunkDir(uploadId: String): Path =
        Paths.get(tempDir(), "chunks", uploadId).toAbsolutePath().normalize()

    private fun chunkFile(uploadId: String, index: Int): Path =
        chunkDir(uploadId).resolve(index.toString())

    private fun listChunksOnDisk(uploadId: String): List<Int> {
        val dir = chunkDir(uploadId)
        if (!Files.exists(dir)) return emptyList()
        return Files.list(dir).use { stream ->
            stream.filter { Files.isRegularFile(it) }
                .map { it.fileName.toString().toIntOrNull() }
                .toList().filterNotNull()
        }
    }

    // ----- 会话 JSON 读写（StringRedisTemplate） -----

    private fun saveSession(session: UploadSession) {
        val json = objectMapper.writeValueAsString(session)
        stringRedis.opsForValue().set(sessionKey(session.uploadId), json, SESSION_TTL)
        stringRedis.opsForValue().set(hashIndexKey(session.hash), session.uploadId, SESSION_TTL)
    }

    private fun getSession(uploadId: String): UploadSession? {
        val json = stringRedis.opsForValue().get(sessionKey(uploadId)) ?: return null
        return runCatching { objectMapper.readValue(json, UploadSession::class.java) }.getOrNull()
    }

    private fun requireSession(uploadId: String): UploadSession {
        return getSession(uploadId)
            ?: throw IllegalArgumentException("上传会话不存在或已过期，请重新初始化：$uploadId")
    }

    private fun findSessionByHash(hash: String): UploadSession? {
        val uploadId = stringRedis.opsForValue().get(hashIndexKey(hash)) ?: return null
        return getSession(uploadId)
    }

    private fun cleanupSession(session: UploadSession) {
        stringRedis.delete(sessionKey(session.uploadId))
        stringRedis.delete(hashIndexKey(session.hash))
        runCatching {
            val dir = chunkDir(session.uploadId)
            if (Files.exists(dir)) {
                Files.walk(dir).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        }
    }

    private fun sessionKey(uploadId: String) = "$REDIS_PREFIX$uploadId"
    private fun hashIndexKey(hash: String) = "$REDIS_HASH_PREFIX$hash"

    private fun ceilDiv(a: Long, b: Long): Long = (a + b - 1) / b

    private fun md5Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("MD5").digest(bytes).toHex()

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    companion object {
        const val CFG_TEMP_DIR = "storage.temp.dir"
        const val DEFAULT_TEMP_DIR = "uploads/temp"
        const val REDIS_PREFIX = "storage:chunk:upload:"
        const val REDIS_HASH_PREFIX = "storage:chunk:hash:"
        val SESSION_TTL: Duration = Duration.ofHours(24)
        const val MAX_CHUNK_SIZE = 50L * 1024 * 1024 // 单片最大 50MB
        const val BUFFER_SIZE = 64 * 1024
    }
}
