package com.soofashion.mpts.module.storage.controller

import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.storage.dto.ChunkUploadResponse
import com.soofashion.mpts.module.storage.dto.UploadCompleteResponse
import com.soofashion.mpts.module.storage.dto.UploadInitRequest
import com.soofashion.mpts.module.storage.dto.UploadInitResponse
import com.soofashion.mpts.module.storage.service.ChunkUploadService
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.core.userdetails.UserDetails
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

/**
 * 通用分片上传接口
 *
 * - init     ：秒传判断 + 创建/恢复上传会话（断点续传）
 * - chunk    ：上传单个分片（幂等）
 * - complete ：合并分片、校验并落地
 * - abort    ：取消并清理
 * - status   ：查询已上传分片
 *
 * 均为管理接口（需登录 + 签名）。
 */
@RestController
@RequestMapping("/api/storage/upload")
class ChunkUploadController(
    private val chunkUploadService: ChunkUploadService
) {

    @RequiresPermission(
        "product:list:create",
        "product:list:edit",
        "product:list:import",
        "product:list:supplier-edit",
        "product:list:price-import",
        "product:qualification:edit",
        "system:config:write",
        "order:jst:import"
    )
    @PostMapping("/init")
    fun init(@RequestBody req: UploadInitRequest): ResponseResult<UploadInitResponse> {
        return try {
            ResponseResult.success(chunkUploadService.init(req))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "初始化上传失败")
        }
    }

    @RequiresPermission(
        "product:list:create",
        "product:list:edit",
        "product:list:import",
        "product:list:supplier-edit",
        "product:list:price-import",
        "product:qualification:edit",
        "system:config:write",
        "order:jst:import"
    )
    @PostMapping("/chunk")
    fun chunk(
        @RequestParam("uploadId") uploadId: String,
        @RequestParam("index") index: Int,
        @RequestParam(value = "chunkHash", required = false) chunkHash: String?,
        @RequestParam("file") file: MultipartFile
    ): ResponseResult<ChunkUploadResponse> {
        return try {
            ResponseResult.success(chunkUploadService.uploadChunk(uploadId, index, chunkHash, file))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "分片上传失败")
        }
    }

    @RequiresPermission(
        "product:list:create",
        "product:list:edit",
        "product:list:import",
        "product:list:supplier-edit",
        "product:list:price-import",
        "product:qualification:edit",
        "system:config:write",
        "order:jst:import"
    )
    @PostMapping("/complete")
    fun complete(@RequestParam("uploadId") uploadId: String): ResponseResult<UploadCompleteResponse> {
        return try {
            ResponseResult.success(chunkUploadService.complete(uploadId, currentUsername()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "合并失败")
        }
    }

    @RequiresPermission(
        "product:list:create",
        "product:list:edit",
        "product:list:import",
        "product:list:supplier-edit",
        "product:list:price-import",
        "product:qualification:edit",
        "system:config:write",
        "order:jst:import"
    )
    @PostMapping("/abort")
    fun abort(@RequestParam("uploadId") uploadId: String): ResponseResult<Boolean> {
        return try {
            chunkUploadService.abort(uploadId)
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "取消失败")
        }
    }

    @RequiresPermission(
        "product:list:create",
        "product:list:edit",
        "product:list:import",
        "product:list:supplier-edit",
        "product:list:price-import",
        "product:qualification:edit",
        "system:config:write",
        "order:jst:import"
    )
    @GetMapping("/status")
    fun status(@RequestParam("uploadId") uploadId: String): ResponseResult<UploadInitResponse> {
        return try {
            ResponseResult.success(chunkUploadService.status(uploadId))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询失败")
        }
    }

    private fun currentUsername(): String {
        val principal = SecurityContextHolder.getContext()?.authentication?.principal
        return if (principal is UserDetails) principal.username else "system"
    }
}
