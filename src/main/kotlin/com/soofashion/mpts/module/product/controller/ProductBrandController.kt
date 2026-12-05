package com.soofashion.mpts.module.product.controller

import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.product.dto.ProductBrandCreateDTO
import com.soofashion.mpts.module.product.dto.ProductBrandUpdateDTO
import com.soofashion.mpts.module.product.entity.ProductBrandEntity
import com.soofashion.mpts.module.product.service.ProductBrandService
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
 * 品牌管理接口：品牌名称与SN绑定，供商品编辑选择与品牌维护
 */
@RestController
@RequestMapping("/api/product/brands")
class ProductBrandController(
    private val productBrandService: ProductBrandService
) {

    /** 品牌列表（品牌管理页查询需 product:brand:view；编辑页下拉、系统配置默认品牌等场景兼容相关权限） */
    @RequiresPermission(
        "product",
        "product:brand",
        "product:brand:view",
        "product:brand:edit",
        "product:brand:delete",
        "product:list:view",
        "product:list:edit",
        "product:qualification:view",
        "product:qualification:edit",
        "system:config:view"
    )
    @GetMapping
    fun list(@RequestParam(required = false) keyword: String? = null): ResponseResult<List<ProductBrandEntity>> {
        return try {
            ResponseResult.success(productBrandService.list(keyword))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询品牌失败")
        }
    }

    @OperationLog(module = "商品管理", action = "新增品牌")
    @RequiresPermission("product:brand:edit")
    @PostMapping
    fun create(@RequestBody request: ProductBrandCreateDTO): ResponseResult<Long> {
        return try {
            ResponseResult.success(productBrandService.create(request))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "新增品牌失败")
        }
    }

    @OperationLog(module = "商品管理", action = "更新品牌")
    @RequiresPermission("product:brand:edit")
    @PutMapping("/{id}")
    fun update(@PathVariable id: Long, @RequestBody request: ProductBrandUpdateDTO): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(productBrandService.update(id, request))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "更新品牌失败")
        }
    }

    @OperationLog(module = "商品管理", action = "删除品牌")
    @RequiresPermission("product:brand:delete")
    @DeleteMapping("/{id}")
    fun delete(@PathVariable id: Long): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(productBrandService.delete(id))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "删除品牌失败")
        }
    }
}
