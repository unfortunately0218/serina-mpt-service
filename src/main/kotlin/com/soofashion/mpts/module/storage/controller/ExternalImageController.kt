package com.soofashion.mpts.module.storage.controller

import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.storage.service.ExternalImageRepairService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * 存量外链图片修复接口：预览数量、分批转存到自有存储。
 */
@RestController
@RequestMapping("/api/storage/external-images")
class ExternalImageController(
    private val repairService: ExternalImageRepairService
) {

    @RequiresPermission("system:config:view")
    @GetMapping("/count")
    fun count(): ResponseResult<Long> = ResponseResult.success(repairService.countExternal())

    @OperationLog(module = "文件存储", action = "外链图片转存")
    @RequiresPermission("system:config:write")
    @PostMapping("/convert")
    fun convert(@RequestParam(defaultValue = "50") limit: Int): ResponseResult<ExternalImageRepairService.ConvertResult> {
        return try {
            ResponseResult.success(repairService.convert(limit))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "外链图片转存失败")
        }
    }
}
