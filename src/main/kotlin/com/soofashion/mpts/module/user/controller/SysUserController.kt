package com.soofashion.mpts.module.user.controller

import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.user.dto.UserCreateDTO
import com.soofashion.mpts.module.user.dto.UserRolesDTO
import com.soofashion.mpts.module.user.dto.UserUpdateDTO
import com.soofashion.mpts.module.user.service.SysUserService
import com.soofashion.mpts.module.user.vo.UserDetailVO
import com.soofashion.mpts.module.user.vo.UserListVO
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
 * 用户管理接口
 */
@RestController
@RequestMapping("/api/user")
class SysUserController(
    private val sysUserService: SysUserService
) {

    /**
     * 用户分页（可选 username / phone / enabled 过滤）
     */
    @RequiresPermission("system:user:view")
    @GetMapping("/page")
    fun page(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) username: String? = null,
        @RequestParam(required = false) phone: String? = null,
        @RequestParam(required = false) enabled: Int? = null
    ): ResponseResult<Page<UserListVO>> {
        return try {
            ResponseResult.success(sysUserService.page(pageNum, pageSize, username, phone, enabled))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询用户列表失败")
        }
    }

    /**
     * 用户详情（含 roleIds / roleCodes）
     */
    @RequiresPermission("system:user:view")
    @GetMapping("/{id}")
    fun detail(@PathVariable id: Long): ResponseResult<UserDetailVO> {
        return try {
            val vo = sysUserService.getDetail(id)
                ?: throw IllegalArgumentException("用户不存在：$id")
            ResponseResult.success(vo)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询用户详情失败")
        }
    }

    /**
     * 创建用户（密码 BCrypt 加密，写 sys_user_role）
     */
    @OperationLog(module = "用户管理", action = "新增用户")
    @RequiresPermission("system:user:create")
    @PostMapping
    fun create(@RequestBody request: UserCreateDTO): ResponseResult<Long> {
        return try {
            ResponseResult.success(sysUserService.create(request))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "创建用户失败")
        }
    }

    /**
     * 更新用户基础信息（不改密码）
     */
    @OperationLog(module = "用户管理", action = "更新用户")
    @RequiresPermission("system:user:edit")
    @PutMapping("/{id}")
    fun update(@PathVariable id: Long, @RequestBody request: UserUpdateDTO): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(sysUserService.update(id, request))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "更新用户失败")
        }
    }

    /**
     * 重置密码
     */
    @OperationLog(module = "用户管理", action = "重置用户密码")
    @RequiresPermission("system:user:reset-password")
    @PutMapping("/{id}/reset-password")
    fun resetPassword(
        @PathVariable id: Long,
        @RequestParam password: String
    ): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(sysUserService.resetPassword(id, password))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "重置密码失败")
        }
    }

    /**
     * 切换启用状态
     */
    @OperationLog(module = "用户管理", action = "更新用户状态")
    @RequiresPermission("system:user:edit")
    @PutMapping("/{id}/status")
    fun updateStatus(
        @PathVariable id: Long,
        @RequestParam enabled: Int
    ): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(sysUserService.updateStatus(id, enabled))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "更新用户状态失败")
        }
    }

    /**
     * 全量替换用户角色
     */
    @OperationLog(module = "用户管理", action = "分配用户角色")
    @RequiresPermission("system:user:assign-role")
    @PutMapping("/{id}/roles")
    fun updateRoles(
        @PathVariable id: Long,
        @RequestBody request: UserRolesDTO
    ): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(sysUserService.updateRoles(id, request.roleIds))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "分配用户角色失败")
        }
    }

    /**
     * 删除用户及其角色关联
     */
    @OperationLog(module = "用户管理", action = "删除用户")
    @RequiresPermission("system:user:delete")
    @DeleteMapping("/{id}")
    fun delete(@PathVariable id: Long): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(sysUserService.delete(id))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "删除用户失败")
        }
    }
}
