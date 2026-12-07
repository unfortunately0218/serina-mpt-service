package com.soofashion.mpts.module.product.controller

import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.product.dto.ProductLockBatchDTO
import com.soofashion.mpts.module.product.dto.ProductLockDTO
import com.soofashion.mpts.module.product.dto.ProductLockGrantDTO
import com.soofashion.mpts.module.product.service.ProductLockService
import com.soofashion.mpts.module.product.vo.ProductLockBatchResultVO
import com.soofashion.mpts.module.product.vo.ProductLockGrantVO
import com.soofashion.mpts.module.product.vo.ProductLockPlatformVO
import com.soofashion.mpts.module.user.security.CustomUserDetails
import org.springframework.beans.factory.annotation.Value
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * 独占款 / 保留款接口
 */
@RestController
@RequestMapping("/api/product/lock")
class ProductLockController(
    private val productLockService: ProductLockService
) {

    /** 主账号：不受平台授权与单平台限制 */
    @Value($$"${system.user.account}")
    private lateinit var mainAccount: String

    /**
     * 平台选项：超管为全部预设平台；普通用户只能用管理员授权的平台
     */
    @RequiresPermission("product:list:view")
    @GetMapping("/platforms")
    fun platforms(): ResponseResult<ProductLockPlatformVO> {
        return try {
            ResponseResult.success(
                productLockService.platformOptions(currentUsername(), isSuperAdmin())
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询平台选项失败")
        }
    }

    /**
     * 全部平台授权记录（用户管理页展示）
     */
    @RequiresPermission("system:user:view")
    @GetMapping("/grants")
    fun grants(): ResponseResult<List<ProductLockGrantVO>> {
        return try {
            ResponseResult.success(productLockService.grants())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询平台授权失败")
        }
    }

    /**
     * 可授权的平台列表（系统预设平台，供用户管理页下拉使用）
     */
    @RequiresPermission("system:user:view")
    @GetMapping("/grant-options")
    fun grantOptions(): ResponseResult<List<String>> {
        return ResponseResult.success(ProductLockService.PLATFORMS)
    }

    /**
     * 管理员给用户指定独占/保留平台（platform 为空则取消授权）
     */
    @OperationLog(module = "用户管理", action = "分配独占/保留平台")
    @RequiresPermission("system:user:assign-role")
    @PutMapping("/grant")
    fun grant(@RequestBody request: ProductLockGrantDTO): ResponseResult<Boolean> {
        return try {
            productLockService.grantPlatform(request.username, request.platform, currentUsername())
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "分配平台失败")
        }
    }

    /**
     * 设置独占款
     */
    @OperationLog(module = "商品管理", action = "设置独占款")
    @RequiresPermission("product:list:edit")
    @PostMapping("/exclusive")
    fun setExclusive(@RequestBody request: ProductLockDTO): ResponseResult<Boolean> {
        return try {
            productLockService.setExclusive(
                request.osn, request.platform, currentUsername(), isSuperAdmin()
            )
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "设置独占款失败")
        }
    }

    /**
     * 取消独占款（只能取消自己设置的）
     */
    @OperationLog(module = "商品管理", action = "取消独占款")
    @RequiresPermission("product:list:edit")
    @DeleteMapping("/exclusive")
    fun cancelExclusive(@RequestParam osn: String): ResponseResult<Boolean> {
        return try {
            productLockService.cancelExclusive(osn, currentUsername())
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "取消独占款失败")
        }
    }

    /**
     * 设置保留款（同一用户对同一款重复设置即修改平台）
     */
    @OperationLog(module = "商品管理", action = "设置保留款")
    @RequiresPermission("product:list:edit")
    @PostMapping("/reserved")
    fun setReserved(@RequestBody request: ProductLockDTO): ResponseResult<Boolean> {
        return try {
            productLockService.setReserved(
                request.osn, request.platform, currentUsername(), isSuperAdmin()
            )
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "设置保留款失败")
        }
    }

    /**
     * 取消保留款（只能取消自己设置的）
     */
    @OperationLog(module = "商品管理", action = "取消保留款")
    @RequiresPermission("product:list:edit")
    @DeleteMapping("/reserved")
    fun cancelReserved(@RequestParam osn: String): ResponseResult<Boolean> {
        return try {
            productLockService.cancelReserved(osn, currentUsername())
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "取消保留款失败")
        }
    }

    /**
     * 批量设置独占 / 保留：逐条独立执行，返回失败明细
     */
    @OperationLog(module = "商品管理", action = "批量设置独占/保留")
    @RequiresPermission("product:list:edit")
    @PostMapping("/batch")
    fun batchSet(@RequestBody request: ProductLockBatchDTO): ResponseResult<ProductLockBatchResultVO> {
        return try {
            ResponseResult.success(
                productLockService.batchSet(
                    request.osns, request.kind, request.platform, request.action,
                    currentUsername(), isSuperAdmin()
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "批量设置失败")
        }
    }

    private fun currentUsername(): String {
        val auth = SecurityContextHolder.getContext().authentication ?: return "system"
        return (auth.principal as? CustomUserDetails)?.username ?: "system"
    }

    /**
     * 主账号（ROLE_ADMIN 或配置的超管账号）：不受平台授权与单平台限制
     */
    private fun isSuperAdmin(): Boolean {
        val auth = SecurityContextHolder.getContext().authentication ?: return false
        if (auth.authorities.any { it.authority == "ROLE_ADMIN" }) return true
        val name = (auth.principal as? CustomUserDetails)?.username ?: return false
        return mainAccount.isNotBlank() && name.equals(mainAccount, ignoreCase = true)
    }
}
