package com.soofashion.mpts.module.product.controller

import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.product.dto.OfferingFieldDTO
import com.soofashion.mpts.module.product.dto.ProductExportSchemeDTO
import com.soofashion.mpts.module.product.dto.ProductExportSchemeSaveDTO
import com.soofashion.mpts.module.product.service.OfferingFields
import com.soofashion.mpts.module.product.service.ProductExportSchemeService
import com.soofashion.mpts.module.user.security.CustomUserDetails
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

/**
 * 商品导出配置：货盘表可选维度 + 服务器保存的导出方案
 */
@RestController
@RequestMapping("/api/product/export")
class ProductExportSchemeController(
    private val schemeService: ProductExportSchemeService
) {

    /**
     * 货盘表可选导出维度（前端勾选面板）
     */
    @RequiresPermission("product:list:export", "product:list:offering-export")
    @GetMapping("/offering/fields")
    fun offeringFields(): ResponseResult<List<OfferingFieldDTO>> =
        ResponseResult.success(
            OfferingFields.ALL.map { OfferingFieldDTO(it.key, it.title, it.group) }
        )

    /**
     * 当前用户的导出方案列表
     */
    @RequiresPermission("product:list:export", "product:list:offering-export")
    @GetMapping("/schemes")
    fun listSchemes(
        @RequestParam(required = false, defaultValue = "OFFERING") exportType: String
    ): ResponseResult<List<ProductExportSchemeDTO>> {
        return try {
            ResponseResult.success(schemeService.list(currentUsername(), exportType))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询导出方案失败")
        }
    }

    /**
     * 新建导出方案（保存勾选的维度）
     */
    @OperationLog(module = "商品管理", action = "新增导出方案")
    @RequiresPermission("product:list:export", "product:list:offering-export")
    @PostMapping("/schemes")
    fun createScheme(@RequestBody request: ProductExportSchemeSaveDTO): ResponseResult<Long> {
        return try {
            ResponseResult.success(schemeService.create(request, currentUsername()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "保存导出方案失败")
        }
    }

    /**
     * 更新导出方案（改名 / 改维度 / 设为默认）
     */
    @OperationLog(module = "商品管理", action = "修改导出方案")
    @RequiresPermission("product:list:export", "product:list:offering-export")
    @PutMapping("/schemes/{id}")
    fun updateScheme(
        @PathVariable id: Long,
        @RequestBody request: ProductExportSchemeSaveDTO
    ): ResponseResult<Boolean> {
        return try {
            schemeService.update(id, request, currentUsername())
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "更新导出方案失败")
        }
    }

    /**
     * 删除导出方案
     */
    @OperationLog(module = "商品管理", action = "删除导出方案")
    @RequiresPermission("product:list:export", "product:list:offering-export")
    @DeleteMapping("/schemes/{id}")
    fun deleteScheme(@PathVariable id: Long): ResponseResult<Boolean> {
        return try {
            schemeService.delete(id, currentUsername())
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "删除导出方案失败")
        }
    }

    private fun currentUsername(): String {
        val auth = SecurityContextHolder.getContext().authentication ?: return "system"
        return (auth.principal as? CustomUserDetails)?.username ?: "system"
    }
}
