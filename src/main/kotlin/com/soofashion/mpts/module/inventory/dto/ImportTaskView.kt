package com.soofashion.mpts.module.inventory.dto

import com.soofashion.mpts.module.product.entity.ImportTaskEntity
import com.soofashion.mpts.module.product.support.ImportProgressRegistry
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 导入任务查询视图：import_task 字段 + 当前实例内存中的实时进度。
 */
data class ImportTaskView(
    val id: Long?,
    val taskType: String,
    val status: String,
    val fileName: String,
    val resultJson: String?,
    val errorMessage: String?,
    val createdBy: String?,
    val createTime: LocalDateTime?,
    val progress: Int,
    val progressMessage: String
) : Serializable {

    companion object {
        fun of(task: ImportTaskEntity, progress: ImportProgressRegistry.Progress?): ImportTaskView =
            ImportTaskView(
                id = task.id,
                taskType = task.taskType,
                status = task.status,
                fileName = task.fileName,
                resultJson = task.resultJson,
                errorMessage = task.errorMessage,
                createdBy = task.createdBy,
                createTime = task.createTime,
                progress = progress?.percent ?: when (task.status) {
                    "COMPLETED" -> 100
                    else -> 0
                },
                progressMessage = progress?.message ?: when (task.status) {
                    "COMPLETED" -> "导入完成"
                    "FAILED" -> "导入失败"
                    "PROCESSING" -> "处理中…"
                    else -> "等待执行"
                }
            )
    }
}
