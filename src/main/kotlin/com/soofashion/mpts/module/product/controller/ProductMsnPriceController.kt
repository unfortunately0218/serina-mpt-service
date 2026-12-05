package com.soofashion.mpts.module.product.controller

import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.mq.AsyncImportSubmitService
import com.soofashion.mpts.common.mq.AsyncImportTypes
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.product.service.ProductMsnPriceService
import com.soofashion.mpts.module.user.security.CustomUserDetails
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * 商品货号含税成本 / 唯品会底价（product_msn_price）
 *
 * 以货号（款号 + 色号）为唯一维度，导入走 MQ 异步任务，接口只提交不入库解析。
 */
@RestController
@RequestMapping("/api/product/msn-price")
class ProductMsnPriceController(
    private val service: ProductMsnPriceService,
    private val asyncImportSubmitService: AsyncImportSubmitService
) {

    /** 下载导入模板（表头 + 填写说明） */
    @RequiresPermission("product:list:price-import")
    @GetMapping("/template")
    fun template(): ResponseEntity<*> {
        return try {
            val file = service.buildImportTemplate()
            val encoded = URLEncoder.encode(file.fileName, StandardCharsets.UTF_8).replace("+", "%20")
            ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''$encoded")
                .contentType(
                    MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                    )
                )
                .body(file.content)
        } catch (e: Exception) {
            ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ResponseResult.error<Any>(e.message ?: "生成导入模板失败"))
        }
    }

    /** 提交成本 / 底价导入任务，返回 taskId（前端轮询 /api/import-tasks/{id}） */
    @OperationLog(module = "商品管理", action = "导入含税成本与唯品会底价")
    @RequiresPermission("product:list:price-import")
    @PostMapping("/import")
    fun import(@RequestParam("file") file: MultipartFile): ResponseResult<Long> {
        return try {
            if (file.isEmpty) return ResponseResult.error("请选择要导入的 Excel 文件")
            val name = file.originalFilename.orEmpty().lowercase()
            if (!name.endsWith(".xlsx") && !name.endsWith(".xls")) {
                return ResponseResult.error("仅支持 .xlsx / .xls 文件")
            }
            ResponseResult.success(
                asyncImportSubmitService.submit(
                    AsyncImportTypes.MSN_PRICE,
                    mapOf("file" to file),
                    currentUsername()
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "提交成本底价导入任务失败")
        }
    }

    private fun currentUsername(): String {
        val auth = SecurityContextHolder.getContext().authentication ?: return "system"
        return (auth.principal as? CustomUserDetails)?.username ?: "system"
    }
}
