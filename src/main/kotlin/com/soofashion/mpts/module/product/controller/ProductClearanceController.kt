package com.soofashion.mpts.module.product.controller

import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.product.dto.ClearanceApproveDTO
import com.soofashion.mpts.module.product.dto.ClearanceBatchApproveDTO
import com.soofashion.mpts.module.product.dto.ClearancePlanSaveDTO
import com.soofashion.mpts.module.product.service.ProductClearanceService
import com.soofashion.mpts.module.product.vo.ClearancePlanDetailVO
import com.soofashion.mpts.module.product.vo.ClearancePlanVO
import com.soofashion.mpts.module.product.vo.ClearanceStyleOptionVO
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
 * 清仓计划接口
 */
@RestController
@RequestMapping("/api/product/clearance")
class ProductClearanceController(
    private val productClearanceService: ProductClearanceService
) {

    @RequiresPermission("product:clearance:view")
    @GetMapping("/plans")
    fun page(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) keyword: String? = null,
        @RequestParam(required = false) status: Int? = null
    ): ResponseResult<Page<ClearancePlanVO>> {
        return try {
            ResponseResult.success(
                productClearanceService.page(
                    pageNum, pageSize.coerceAtMost(100), keyword, status,
                    currentUsername(), isAdmin()
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询清仓计划失败")
        }
    }

    @RequiresPermission("product:clearance:view")
    @GetMapping("/plans/{id}")
    fun detail(@PathVariable id: Long): ResponseResult<ClearancePlanDetailVO> {
        return try {
            ResponseResult.success(
                productClearanceService.detail(id, currentUsername(), isAdmin())
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询清仓计划失败")
        }
    }

    @OperationLog(module = "清仓计划", action = "创建清仓计划")
    @RequiresPermission("product:clearance:create")
    @PostMapping("/plans")
    fun create(@RequestBody request: ClearancePlanSaveDTO): ResponseResult<Long> {
        return try {
            ResponseResult.success(
                productClearanceService.create(request, currentUsername(), currentUserId())
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "创建清仓计划失败")
        }
    }

    @OperationLog(module = "清仓计划", action = "编辑清仓计划")
    @RequiresPermission("product:clearance:edit")
    @PutMapping("/plans/{id}")
    fun update(
        @PathVariable id: Long,
        @RequestBody request: ClearancePlanSaveDTO
    ): ResponseResult<Boolean> {
        return try {
            productClearanceService.update(id, request, currentUsername(), isAdmin())
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "编辑清仓计划失败")
        }
    }

    @OperationLog(module = "清仓计划", action = "提交清仓计划审批")
    @RequiresPermission("product:clearance:edit")
    @PostMapping("/plans/{id}/submit")
    fun submit(@PathVariable id: Long): ResponseResult<Boolean> {
        return try {
            productClearanceService.submit(id, currentUsername(), isAdmin())
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "提交审批失败")
        }
    }

    @OperationLog(module = "清仓计划", action = "撤回清仓提交")
    @RequiresPermission("product:clearance:withdraw")
    @PostMapping("/plans/{id}/withdraw")
    fun withdraw(@PathVariable id: Long): ResponseResult<Boolean> {
        return try {
            productClearanceService.withdraw(id, currentUsername(), isAdmin())
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "撤回提交失败")
        }
    }

    @OperationLog(module = "清仓计划", action = "推进清仓计划")
    @RequiresPermission("product:clearance:start")
    @PostMapping("/plans/{id}/start")
    fun start(@PathVariable id: Long): ResponseResult<Boolean> {
        return try {
            productClearanceService.start(id, currentUsername(), isAdmin())
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "推进清仓计划失败")
        }
    }

    @OperationLog(module = "清仓计划", action = "删除清仓计划")
    @RequiresPermission("product:clearance:delete")
    @DeleteMapping("/plans/{id}")
    fun delete(@PathVariable id: Long): ResponseResult<Boolean> {
        return try {
            productClearanceService.delete(id, currentUsername(), isAdmin())
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "删除清仓计划失败")
        }
    }

    @OperationLog(module = "清仓计划", action = "审批清仓款")
    @RequiresPermission("product:clearance:approve")
    @PostMapping("/styles/{id}/approve")
    fun approve(
        @PathVariable id: Long,
        @RequestBody request: ClearanceApproveDTO
    ): ResponseResult<Boolean> {
        return try {
            productClearanceService.approve(id, request, currentUsername())
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "审批清仓款失败")
        }
    }

    @OperationLog(module = "清仓计划", action = "批量审批清仓款")
    @RequiresPermission("product:clearance:approve")
    @PostMapping("/plans/{planId}/approve-batch")
    fun approveBatch(
        @PathVariable planId: Long,
        @RequestBody request: ClearanceBatchApproveDTO
    ): ResponseResult<Int> {
        return try {
            ResponseResult.success(
                productClearanceService.approveBatch(
                    planId,
                    request.styleIds,
                    ClearanceApproveDTO(request.approved, request.remark),
                    currentUsername()
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "批量审批清仓款失败")
        }
    }

    @RequiresPermission("product:clearance:view")
    @GetMapping("/style-options")
    fun styleOptions(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) keyword: String? = null,
        @RequestParam(required = false) osn: List<String>? = null,
        @RequestParam(required = false) msn: List<String>? = null,
        @RequestParam(required = false) category: List<String>? = null,
        @RequestParam(required = false) brandSn: List<String>? = null,
        @RequestParam(required = false) supplier: List<String>? = null,
        @RequestParam(required = false) supplierCode: List<String>? = null,
        @RequestParam(required = false) tags: List<String>? = null,
        @RequestParam(required = false) seasons: List<String>? = null,
        @RequestParam(required = false) excludePlanId: Long? = null
    ): ResponseResult<Page<ClearanceStyleOptionVO>> {
        return try {
            ResponseResult.success(
                productClearanceService.styleOptions(
                    pageNum, pageSize.coerceAtMost(100), keyword,
                    osn, msn,
                    category, brandSn, supplier, supplierCode, tags, seasons, excludePlanId
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询款式失败")
        }
    }

    @RequiresPermission("product:clearance:view")
    @GetMapping("/style-categories")
    fun styleCategories(): ResponseResult<List<String>> {
        return try {
            ResponseResult.success(productClearanceService.styleCategories())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询品类失败")
        }
    }

    private fun currentUsername(): String {
        val auth = SecurityContextHolder.getContext().authentication ?: return "system"
        return (auth.principal as? CustomUserDetails)?.username ?: "system"
    }

    private fun currentUserId(): Long {
        val auth = SecurityContextHolder.getContext().authentication ?: return 0
        return (auth.principal as? CustomUserDetails)?.getUserId() ?: 0
    }

    private fun isAdmin(): Boolean {
        val auth = SecurityContextHolder.getContext().authentication ?: return false
        return auth.authorities.any { it.authority == "ROLE_ADMIN" }
    }
}
