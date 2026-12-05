package com.soofashion.mpts.module.storage.dto

/**
 * 存储迁移请求
 *
 * @param sourceProvider 源存储；null/auto 表示自动识别（记录表 + URL 前缀 + 本地探测）
 * @param targetProvider 目标存储；null 表示当前配置的存储
 * @param deleteSource   迁移成功并更新引用后删除源文件
 * @param switchProvider 目标与当前不同时，全部成功后自动切换 storage.provider
 */
data class StorageMigrationRequest(
    val sourceProvider: String? = null,
    val targetProvider: String? = null,
    val deleteSource: Boolean = false,
    /** 目标与当前不同时，默认在全部成功后切换，避免引用已更新但当前存储未切换导致 404 */
    val switchProvider: Boolean = true
)

/** 预览：按源存储分组的待迁移统计 */
data class MigrationProviderStat(
    val provider: String,
    val label: String,
    val files: Int,
    val refs: Int
)

/** 迁移预览 */
data class StorageMigrationPreview(
    val targetProvider: String,
    val targetLabel: String,
    val currentProvider: String,
    /** 去重后的待迁移物理文件数 */
    val totalFiles: Int,
    /** 待更新的业务引用行数 */
    val totalRefs: Int,
    /** 已在目标存储且已是 md5 key，无需处理 */
    val alreadyTarget: Int,
    /** 无法识别归属的外部链接 */
    val externalRefs: Int,
    val sources: List<MigrationProviderStat>
)

/** 迁移任务进度 */
data class StorageMigrationStatus(
    val id: String,
    val status: String,
    val targetProvider: String,
    val targetLabel: String,
    val currentProvider: String,
    val percent: Int,
    val total: Int,
    val processed: Int,
    val migrated: Int,
    val skipped: Int,
    val failed: Int,
    val message: String,
    val switched: Boolean,
    val startedAt: Long,
    val finishedAt: Long? = null,
    val errors: List<String> = emptyList()
)
