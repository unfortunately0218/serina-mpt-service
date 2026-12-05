package com.soofashion.mpts.module.product.controller

import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.product.dto.FabricRequiredBatchDTO
import com.soofashion.mpts.module.product.dto.QualificationDeleteBatchDTO
import com.soofashion.mpts.module.product.dto.QualificationFabricBatchDTO
import com.soofashion.mpts.module.product.dto.QualificationFileSaveDTO
import com.soofashion.mpts.module.product.dto.QualificationReportBindDTO
import com.soofashion.mpts.module.product.dto.QualificationReportLibraryUpdateDTO
import com.soofashion.mpts.module.product.dto.QualificationJoinDTO
import com.soofashion.mpts.module.product.dto.QualificationReportMetaDTO
import com.soofashion.mpts.module.product.dto.QualificationReportNoDetectDTO
import com.soofashion.mpts.module.product.dto.QualificationReportSaveDTO
import com.soofashion.mpts.module.product.dto.QualificationWordExportDTO
import com.soofashion.mpts.module.product.dto.QualificationZipExportDTO
import com.soofashion.mpts.module.product.service.ProductQualificationExportService
import com.soofashion.mpts.module.product.service.ProductQualificationService
import com.soofashion.mpts.module.product.vo.QualificationDetailVO
import com.soofashion.mpts.module.product.vo.QualificationListItemVO
import com.soofashion.mpts.module.product.vo.QualificationReportLibraryVO
import com.soofashion.mpts.module.user.security.CustomUserDetails
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.core.io.InputStreamResource
import org.springframework.core.io.Resource
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.io.FilterInputStream
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * 商品资质管理：质检报告（按颜色 + 部位）、标签图、面料成分证明材料与导出
 */
@RestController
@RequestMapping("/api/product/qualification")
class ProductQualificationController(
    private val qualificationService: ProductQualificationService,
    private val qualificationExportService: ProductQualificationExportService
) {

    /** 资质列表（商品 + 资质汇总） */
    @RequiresPermission("product:qualification:view")
    @GetMapping("/list")
    fun list(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) name: String? = null,
        @RequestParam(required = false) osn: List<String>? = null,
        @RequestParam(required = false) category: List<String>? = null,
        @RequestParam(required = false) brandSn: List<String>? = null,
        @RequestParam(required = false) fabricRequired: Boolean? = null,
        @RequestParam(required = false) fabricUploaded: Boolean? = null
    ): ResponseResult<Page<QualificationListItemVO>> {
        return try {
            ResponseResult.success(
                qualificationService.page(
                    pageNum, pageSize, name, osn, category, brandSn, fabricRequired, fabricUploaded
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询商品资质失败")
        }
    }

    /** 款级资质详情 */
    @RequiresPermission("product:qualification:view")
    @GetMapping("/detail/{osn}")
    fun detail(@PathVariable osn: String): ResponseResult<QualificationDetailVO> {
        return try {
            ResponseResult.success(qualificationService.detail(osn))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询商品资质详情失败")
        }
    }

    // ====================== 质检报告 ======================

    /** 从商品列表选取款号加入资质流程 */
    @OperationLog(module = "商品资质", action = "新增资质款号")
    @RequiresPermission("product:qualification:edit")
    @PostMapping("/join")
    fun join(@RequestBody request: QualificationJoinDTO): ResponseResult<Int> {
        return try {
            ResponseResult.success(qualificationService.joinFlow(request.osns, currentUsername()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "新增资质款号失败")
        }
    }

    /** 已上传报告库（绑定用） */
    @RequiresPermission("product:qualification:view")
    @GetMapping("/report/library")
    fun reportLibrary(
        @RequestParam(required = false) keyword: String? = null
    ): ResponseResult<List<QualificationReportLibraryVO>> {
        return try {
            ResponseResult.success(qualificationService.reportLibrary(keyword))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询质检报告库失败")
        }
    }

    @OperationLog(module = "商品资质", action = "上传质检报告")
    @RequiresPermission("product:qualification:edit")
    @PostMapping("/report")
    fun addReports(@RequestBody request: QualificationReportSaveDTO): ResponseResult<Int> {
        return try {
            ResponseResult.success(qualificationService.addReports(request, currentUsername()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "上传质检报告失败")
        }
    }

    /** 自动检测报告编号（PDF 首页文本 / 文件名） */
    @RequiresPermission("product:qualification:edit")
    @PostMapping("/report/detect-no")
    fun detectReportNo(
        @RequestBody request: QualificationReportNoDetectDTO
    ): ResponseResult<String> {
        return try {
            ResponseResult.success(
                qualificationService.detectReportNo(request.storageKey, request.fileName)
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "识别报告编号失败")
        }
    }

    @OperationLog(module = "商品资质", action = "绑定质检报告")
    @RequiresPermission("product:qualification:edit")
    @PostMapping("/report/bind")
    fun bindReports(@RequestBody request: QualificationReportBindDTO): ResponseResult<Int> {
        return try {
            ResponseResult.success(qualificationService.bindReports(request, currentUsername()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "绑定质检报告失败")
        }
    }

    @OperationLog(module = "商品资质", action = "编辑质检报告")
    @RequiresPermission("product:qualification:edit")
    @PutMapping("/report/library")
    fun updateReportLibrary(
        @RequestBody request: QualificationReportLibraryUpdateDTO
    ): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(
                qualificationService.updateReportLibrary(
                    request.storageKey,
                    request.fileName,
                    request.material,
                    request.reportNo
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "编辑质检报告失败")
        }
    }

    @OperationLog(module = "商品资质", action = "编辑质检报告信息")
    @RequiresPermission("product:qualification:edit")
    @PutMapping("/report/{id}/meta")
    fun updateReportMeta(
        @PathVariable id: Long,
        @RequestBody request: QualificationReportMetaDTO
    ): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(qualificationService.updateReportMeta(id, request))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "编辑质检报告信息失败")
        }
    }

    @OperationLog(module = "商品资质", action = "删除质检报告")
    @RequiresPermission("product:qualification:delete")
    @DeleteMapping("/report/{id}")
    fun deleteReport(@PathVariable id: Long): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(qualificationService.deleteReport(id))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "删除质检报告失败")
        }
    }

    /** 下载单条报告文件，文件名按「款号-报告编号」生成 */
    @RequiresPermission("product:qualification:view")
    @GetMapping("/report/{id}/download")
    fun downloadReport(@PathVariable id: Long): ResponseEntity<Resource> {
        val file = qualificationService.openReportFile(id)
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, attachmentHeader(file.fileName))
            .contentType(MediaType.parseMediaType(file.contentType))
            .apply { if (file.size > 0) contentLength(file.size) }
            .body(InputStreamResource(file.stream))
    }

    // ====================== 标签图 ======================

    @OperationLog(module = "商品资质", action = "上传标签图")
    @RequiresPermission("product:qualification:edit")
    @PostMapping("/label")
    fun addLabels(@RequestBody request: QualificationFileSaveDTO): ResponseResult<Int> {
        return try {
            ResponseResult.success(qualificationService.addLabels(request, currentUsername()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "上传标签图失败")
        }
    }

    @OperationLog(module = "商品资质", action = "删除标签图")
    @RequiresPermission("product:qualification:delete")
    @DeleteMapping("/label/{id}")
    fun deleteLabel(@PathVariable id: Long): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(qualificationService.deleteLabel(id))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "删除标签图失败")
        }
    }

    // ====================== 面料成分证明 ======================

    @OperationLog(module = "商品资质", action = "上传面料成分证明")
    @RequiresPermission("product:qualification:edit")
    @PostMapping("/fabric")
    fun addFabricFiles(@RequestBody request: QualificationFileSaveDTO): ResponseResult<Int> {
        return try {
            ResponseResult.success(qualificationService.addFabricFiles(request, currentUsername()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "上传面料成分证明失败")
        }
    }

    @OperationLog(module = "商品资质", action = "删除面料成分证明")
    @RequiresPermission("product:qualification:delete")
    @DeleteMapping("/fabric/{id}")
    fun deleteFabricFile(@PathVariable id: Long): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(qualificationService.deleteFabricFile(id))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "删除面料成分证明失败")
        }
    }

    /** 批量修改面料成分证明文件 */
    @OperationLog(module = "商品资质", action = "批量修改面料成分证明")
    @RequiresPermission("product:qualification:edit")
    @PostMapping("/fabric/batch")
    fun batchFabricFiles(@RequestBody request: QualificationFabricBatchDTO): ResponseResult<Int> {
        return try {
            ResponseResult.success(qualificationService.batchFabricFiles(request, currentUsername()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "批量修改面料成分证明失败")
        }
    }

    /** 删除整款资质（报告/标签/证明/证明需求） */
    @OperationLog(module = "商品资质", action = "删除商品资质")
    @RequiresPermission("product:qualification:delete")
    @PostMapping("/delete")
    fun deleteQualification(@RequestBody request: QualificationDeleteBatchDTO): ResponseResult<Int> {
        return try {
            ResponseResult.success(qualificationService.deleteQualification(request))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "删除商品资质失败")
        }
    }

    /** 单个/批量设置面料成分证明需求 */
    @OperationLog(module = "商品资质", action = "设置面料成分证明需求")
    @RequiresPermission("product:qualification:edit")
    @PutMapping("/fabric-required")
    fun setFabricRequired(@RequestBody request: FabricRequiredBatchDTO): ResponseResult<Int> {
        return try {
            ResponseResult.success(qualificationService.setFabricRequired(request, currentUsername()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "设置面料成分证明需求失败")
        }
    }

    // ====================== 导出 ======================

    /** 导出面料成分证明盖章模板（Word） */
    @OperationLog(module = "商品资质", action = "导出面料成分证明模板")
    @RequiresPermission("product:qualification:export")
    @PostMapping("/export/word")
    fun exportWord(@RequestBody request: QualificationWordExportDTO): ResponseEntity<ByteArray> {
        val bytes = qualificationExportService.exportWord(
            request.companyName, request.brandName, request.osns
        )
        return ResponseEntity.ok()
            .header(
                HttpHeaders.CONTENT_DISPOSITION,
                attachmentHeader(qualificationExportService.wordFileName())
            )
            .contentType(MediaType.parseMediaType(DOCX_CONTENT_TYPE))
            .body(bytes)
    }

    /** 导出质检报告包（ZIP，每款一个文件夹） */
    @OperationLog(module = "商品资质", action = "导出质检报告包")
    @RequiresPermission("product:qualification:export")
    @PostMapping("/export/report-package")
    fun exportReportPackage(@RequestBody request: QualificationZipExportDTO): ResponseEntity<Resource> {
        val osns = request.osns.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (osns.isEmpty() || qualificationService.productsByOsns(osns).isEmpty()) {
            throw IllegalArgumentException("请先选择需要导出的款")
        }
        val fileName = qualificationExportService.zipFileName()
        val file = qualificationExportService.buildReportZip(osns)
        val size = runCatching { Files.size(file) }.getOrDefault(0L)
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, attachmentHeader(fileName))
            .contentType(MediaType.parseMediaType(ZIP_CONTENT_TYPE))
            .apply { if (size > 0) contentLength(size) }
            .body(InputStreamResource(DeleteOnCloseInputStream(file)))
    }

    // ====================== 私有工具 ======================

    private fun currentUsername(): String {
        val auth = SecurityContextHolder.getContext().authentication ?: return "system"
        return (auth.principal as? CustomUserDetails)?.username ?: "system"
    }

    private fun attachmentHeader(fileName: String): String {
        val encoded = URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20")
        return "attachment; filename*=UTF-8''$encoded"
    }

    companion object {
        private const val DOCX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        private const val ZIP_CONTENT_TYPE = "application/zip"
    }
}

/** 响应流读取结束后删除临时 ZIP，避免临时文件堆积 */
private class DeleteOnCloseInputStream(file: Path) : FilterInputStream(Files.newInputStream(file)) {
    private val path: Path = file

    override fun close() {
        try {
            super.close()
        } finally {
            runCatching { Files.deleteIfExists(path) }
        }
    }
}
