package com.soofashion.mpts.common.mq

import com.soofashion.mpts.module.product.dao.ImportTaskMapper
import com.soofashion.mpts.module.product.entity.ImportTaskEntity
import com.soofashion.mpts.module.storage.service.FileStorageService
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.web.multipart.MultipartFile
import tools.jackson.databind.ObjectMapper
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * 通用异步导入提交端
 *
 * HTTP 线程只做三件事：文件落存储、写 import_task、入队，随后立即返回 taskId；
 * 真正的解析由 MQ worker 线程上的 [GenericImportJobHandler] 完成。
 */
@Service
class AsyncImportSubmitService(
    private val importTaskMapper: ImportTaskMapper,
    private val fileStorageService: FileStorageService,
    private val taskQueue: TaskQueue,
    private val objectMapper: ObjectMapper,
    private val genericImportJobHandler: GenericImportJobHandler
) {

    private val log = LoggerFactory.getLogger(AsyncImportSubmitService::class.java)

    private val stampFmt = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS")

    /** 仅落存储，返回存储 key（供沿用原有导入任务通道的老接口使用） */
    fun storeFile(taskType: String, file: MultipartFile): String {
        val original = file.originalFilename?.takeIf { it.isNotBlank() } ?: "upload"
        val safe = original.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").takeLast(80)
        val key = "import-task/$taskType/${LocalDateTime.now().format(stampFmt)}-" +
            "${UUID.randomUUID().toString().take(8)}-$safe"
        // 流式写入，避免大文件（如 95MB 聚水潭导出）在 HTTP 线程整份进堆
        file.inputStream.use { input ->
            fileStorageService.store(key, input, file.size, file.contentType)
        }
        return key
    }

    /**
     * 提交一个异步导入任务
     *
     * @param taskType 任务类型（见 [AsyncImportTypes]）
     * @param files form 字段名 -> 文件
     * @param operator 提交人
     * @param extra 附加参数（账期、用户ID等），执行时原样传给 runner
     * @return import_task 主键
     */
    fun submit(
        taskType: String,
        files: Map<String, MultipartFile>,
        operator: String,
        extra: Map<String, Any?> = emptyMap()
    ): Long {
        require(files.isNotEmpty()) { "请选择要导入的文件" }
        val keys = files.mapValues { (_, file) -> storeFile(taskType, file) }
        val displayName = files.entries.firstOrNull()?.value?.originalFilename.orEmpty()

        val task = ImportTaskEntity(
            taskType = taskType,
            storageKey = keys.values.first(),
            fileName = displayName,
            payloadJson = objectMapper.writeValueAsString(
                mapOf("operator" to operator, "files" to keys, "extra" to extra)
            ),
            createdBy = operator
        )
        importTaskMapper.insert(task)
        val taskId = task.id ?: error("导入任务落库失败")

        val payload = objectMapper.writeValueAsString(
            mapOf("operator" to operator, "files" to keys, "extra" to extra)
        )
        val queued = taskQueue.publish(
            TaskJob(jobType = AsyncImportTypes.jobTypeOf(taskType), taskId = taskId, payload = payload)
        )
        if (!queued) {
            log.warn("任务队列不可用，导入任务 {} 降级到本地线程池执行", taskId)
            genericImportJobHandler.executeAsync(taskId)
        }
        return taskId
    }

    /** 按任务ID回读（轮询接口用） */
    fun getTask(taskId: Long): ImportTaskEntity? = importTaskMapper.selectById(taskId)

    /**
     * 提交一个已经落在存储里的文件（分片上传完成后的 key），避免 95MB 级文件在 HTTP 线程再读一遍内存。
     */
    fun submitStored(
        taskType: String,
        storageKey: String,
        fileName: String,
        operator: String,
        extra: Map<String, Any?> = emptyMap()
    ): Long {
        require(storageKey.isNotBlank()) { "文件存储 key 不能为空" }
        val files = mapOf("file" to storageKey)
        val payload = objectMapper.writeValueAsString(
            mapOf("operator" to operator, "files" to files, "extra" to extra)
        )
        val task = ImportTaskEntity(
            taskType = taskType,
            storageKey = storageKey,
            fileName = fileName,
            payloadJson = payload,
            createdBy = operator
        )
        importTaskMapper.insert(task)
        val taskId = task.id ?: error("导入任务落库失败")
        val queued = taskQueue.publish(
            TaskJob(jobType = AsyncImportTypes.jobTypeOf(taskType), taskId = taskId, payload = payload)
        )
        if (!queued) {
            log.warn("任务队列不可用，导入任务 {} 降级到本地线程池执行", taskId)
            genericImportJobHandler.executeAsync(taskId)
        }
        return taskId
    }
}
