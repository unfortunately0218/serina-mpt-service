package com.soofashion.mpts.module.product.dto

import java.io.Serializable

/** 已上传文件（前端分片上传完成后回传） */
data class QualificationFileDTO(
    val storageKey: String? = null,
    val fileName: String? = null,
    val fileSize: Long = 0,
    val contentType: String? = null
) : Serializable

/** 新增质检报告：颜色 × 部位可多选，任一侧为空表示全部 */
data class QualificationReportSaveDTO(
    val osn: String? = null,
    val colors: List<String> = emptyList(),
    val parts: List<String> = emptyList(),
    val material: String = "",
    val reportNo: String = "",
    val files: List<QualificationFileDTO> = emptyList()
) : Serializable

/** 编辑报告库条目（名称/部位材质/报告编号，同一存储文件的所有绑定记录同步更新） */
data class QualificationReportLibraryUpdateDTO(
    val storageKey: String = "",
    val fileName: String = "",
    val material: String = "",
    val reportNo: String = ""
) : Serializable

/** 编辑某条质检报告绑定：颜色 × 部位可多选，材质/编号/文件应用到所选组合 */
data class QualificationReportMetaDTO(
    val colors: List<String> = emptyList(),
    val parts: List<String> = emptyList(),
    val color: String = "",
    val part: String = "",
    val material: String = "",
    val reportNo: String = "",
    val file: QualificationFileDTO? = null
) : Serializable

/** 绑定已上传的质检报告到目标款/颜色/部位（颜色 × 部位可多选，按存储 key 去重） */
data class QualificationReportBindDTO(
    val osn: String? = null,
    val colors: List<String> = emptyList(),
    val parts: List<String> = emptyList(),
    val storageKeys: List<String> = emptyList()
) : Serializable

/** 标签图 / 面料证明新增 */
data class QualificationFileSaveDTO(
    val osn: String? = null,
    val files: List<QualificationFileDTO> = emptyList()
) : Serializable

/** 从商品列表选取款号加入资质流程 */
data class QualificationJoinDTO(
    val osns: List<String> = emptyList()
) : Serializable

/** 质检报告编号自动检测请求 */
data class QualificationReportNoDetectDTO(
    val storageKey: String = "",
    val fileName: String = ""
) : Serializable

/** 批量设置面料成分证明需求 */
data class FabricRequiredBatchDTO(
    val osns: List<String> = emptyList(),
    val required: Boolean = false
) : Serializable

/** 批量修改面料成分证明文件：overwrite=true 时先清空所选商品已有证明 */
data class QualificationFabricBatchDTO(
    val osns: List<String> = emptyList(),
    val overwrite: Boolean = false,
    val files: List<QualificationFileDTO> = emptyList()
) : Serializable

/** 批量删除商品资质 */
data class QualificationDeleteBatchDTO(
    val osns: List<String> = emptyList()
) : Serializable

/** 面料成分证明 Word 盖章模板导出 */
data class QualificationWordExportDTO(
    val osns: List<String> = emptyList(),
    val companyName: String = "",
    val brandName: String = ""
) : Serializable

/** 质检报告包导出 */
data class QualificationZipExportDTO(
    val osns: List<String> = emptyList()
) : Serializable
