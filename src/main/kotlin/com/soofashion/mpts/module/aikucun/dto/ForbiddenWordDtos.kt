package com.soofashion.mpts.module.aikucun.dto

/** 违禁词新增/编辑 */
data class ForbiddenWordInput(
    val word: String? = null,
    val category: String? = null,
    val remark: String? = null,
    val enabled: Boolean? = null
)

/** 违禁词批量新增 */
data class ForbiddenBatchInput(
    val words: List<String> = emptyList(),
    val category: String? = null,
    val remark: String? = null
)

/** 文本字段命中 */
data class ForbiddenTextHit(
    val word: String,
    val field: String,
    val value: String
)

/** 单张将上传图片的检查结果（hits 为空表示通过） */
data class ForbiddenImageHit(
    val localUrl: String,
    val sceneName: String? = null,
    val msn: String? = null,
    val hits: List<String> = emptyList()
)

/** 发布前违禁词检查结果 */
data class ForbiddenCheckResult(
    val passed: Boolean = true,
    val checkedWords: Int = 0,
    val textHits: List<ForbiddenTextHit> = emptyList(),
    val imageHits: List<ForbiddenImageHit> = emptyList()
)
