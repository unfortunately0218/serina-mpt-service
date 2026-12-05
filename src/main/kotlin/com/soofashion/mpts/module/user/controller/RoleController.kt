package com.soofashion.mpts.module.user.controller

import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.user.dto.RoleCreateDTO
import com.soofashion.mpts.module.user.dto.RoleUpdateDTO
import com.soofashion.mpts.module.user.dto.RolePermissionUpdateDTO
import com.soofashion.mpts.module.user.service.SysPermissionService
import com.soofashion.mpts.module.user.service.SysRoleService
import com.soofashion.mpts.module.user.vo.PermissionTreeNode
import com.soofashion.mpts.module.user.vo.RoleVO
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
 * 角色管理接口
 */
@RestController
@RequestMapping("/api/role")
class RoleController(
    private val sysRoleService: SysRoleService,
    private val sysPermissionService: SysPermissionService
) {

    /**
     * 全部可分配角色（用户分配角色下拉）
     */
    @RequiresPermission("system:role:view", "system:user:view")
    @GetMapping("/list")
    fun list(): ResponseResult<List<RoleVO>> {
        return try {
            ResponseResult.success(sysRoleService.list())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询角色列表失败")
        }
    }

    /**
     * 角色分页（可选 roleName / roleCode 模糊搜索）
     */
    @RequiresPermission("system:role:view")
    @GetMapping("/page")
    fun page(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) roleName: String? = null,
        @RequestParam(required = false) roleCode: String? = null
    ): ResponseResult<Page<RoleVO>> {
        return try {
            ResponseResult.success(sysRoleService.page(pageNum, pageSize, roleName, roleCode))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询角色分页失败")
        }
    }

    /**
     * 新建角色
     */
    @OperationLog(module = "角色管理", action = "新增角色")
    @RequiresPermission("system:role:create")
    @PostMapping
    fun create(@RequestBody request: RoleCreateDTO): ResponseResult<Long> {
        return try {
            ResponseResult.success(sysRoleService.create(request))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "新建角色失败")
        }
    }

    /**
     * 更新角色
     */
    @OperationLog(module = "角色管理", action = "更新角色")
    @RequiresPermission("system:role:edit")
    @PutMapping("/{id}")
    fun update(@PathVariable id: Long, @RequestBody request: RoleUpdateDTO): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(sysRoleService.update(id, request))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "更新角色失败")
        }
    }

    /**
     * 删除角色（仍有用户关联则报错）
     */
    @OperationLog(module = "角色管理", action = "删除角色")
    @RequiresPermission("system:role:delete")
    @DeleteMapping("/{id}")
    fun delete(@PathVariable id: Long): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(sysRoleService.delete(id))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "删除角色失败")
        }
    }

    /**
     * 权限树（供角色分配权限使用）
     */
    @RequiresPermission("system:role:view")
    @GetMapping("/permissions/tree")
    fun permissionTree(): ResponseResult<List<PermissionTreeNode>> {
        return try {
            ResponseResult.success(sysPermissionService.getPermissionTree())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询权限树失败")
        }
    }

    /**
     * 查询角色的权限 ID 列表
     */
    @RequiresPermission("system:role:view")
    @GetMapping("/{id}/permissions")
    fun rolePermissions(@PathVariable id: Long): ResponseResult<List<Long>> {
        return try {
            ResponseResult.success(sysPermissionService.getRolePermissionIds(id))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询角色权限失败")
        }
    }

    /**
     * 更新角色的权限（全量替换）
     */
    @OperationLog(module = "角色管理", action = "分配角色权限")
    @RequiresPermission("system:role:assign-permission")
    @PutMapping("/{id}/permissions")
    fun updateRolePermissions(
        @PathVariable id: Long,
        @RequestBody request: RolePermissionUpdateDTO
    ): ResponseResult<Boolean> {
        return try {
            sysPermissionService.updateRolePermissions(id, request.permissionIds)
            ResponseResult.success(true)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "更新角色权限失败")
        }
    }
}
