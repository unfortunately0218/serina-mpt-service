package com.soofashion.mpts.module.storage.dto

/**
 * 分片上传初始化请求
 */
data class UploadInitRequest(
    /** 整文件内容 hash（前端计算，MD5 或 SHA-256，需与后端算法一致，默认 MD5） */
    val hash: String = "",
    /** 原始文件名（含扩展名） */
    val fileName: String = "",
    /** 文件总大小（字节） */
    val fileSize: Long = 0,
    /** 每片大小（字节） */
    val chunkSize: Long = 0,
    /** 业务类型：archive/zip、archive/excel、product-image 等 */
    val bizType: String? = null,
    /** 内容类型 */
    val contentType: String? = null
)

/**
 * 分片上传初始化响应
 *
 * - instant=true：命中秒传，uploadId 为 null，直接使用 url。
 * - instant=false：使用 uploadId 继续上传分片，uploadedChunks 为已存在分片（断点续传）。
 */
data class UploadInitResponse(
    val instant: Boolean = false,
    val uploadId: String? = null,
    val url: String? = null,
    val key: String? = null,
    val fileName: String = "",
    val fileSize: Long = 0,
    val chunkSize: Long = 0,
    val totalChunks: Int = 0,
    val uploadedChunks: List<Int> = emptyList()
)

/**
 * 分片上传响应
 */
data class ChunkUploadResponse(
    val uploadId: String,
    val index: Int,
    val uploadedChunks: List<Int>,
    val finished: Boolean
)

/**
 * 分片合并完成响应
 */
data class UploadCompleteResponse(
    val key: String,
    val url: String,
    val hash: String,
    val fileName: String,
    val fileSize: Long,
    val provider: String,
    val contentType: String?
)
