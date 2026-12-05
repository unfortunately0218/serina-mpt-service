package com.soofashion.mpts.module.user.service

import com.soofashion.mpts.module.user.dao.SysUserMapper
import com.soofashion.mpts.module.user.security.CustomUserDetails
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Service

/**
 * 角色身份等级（0 最高，数字越大权限越小）。
 *
 * 当前登录用户的等级取其所有角色中的最小等级；无角色视为最低等级。
 * 只能操作等级严格大于自己的用户/角色，只能分配等级严格大于自己的角色。
 */
@Service
class RoleHierarchyService(
    private val sysUserMapper: SysUserMapper
) {

    fun currentUserId(): Long {
        val authentication = SecurityContextHolder.getContext().authentication
            ?: throw IllegalStateException("未登录")
        val principal = authentication.principal as? CustomUserDetails
            ?: throw IllegalStateException("未登录")
        return principal.getUserId()
    }

    fun currentLevel(): Int {
        return sysUserMapper.selectMinRoleLevelByUserId(currentUserId()) ?: NO_ROLE_LEVEL
    }

    /** 目标用户的有效等级（多角色取最高权限，即最小等级） */
    fun userLevel(userId: Long): Int {
        return sysUserMapper.selectMinRoleLevelByUserId(userId) ?: NO_ROLE_LEVEL
    }

    fun assertCanOperateLevel(targetLevel: Int) {
        if (targetLevel <= currentLevel()) {
            throw IllegalArgumentException("不能操作身份等级大于或等于自己的用户或角色")
        }
    }

    fun assertAssignableRole(roleLevel: Int) {
        if (roleLevel <= currentLevel()) {
            throw IllegalArgumentException("不能分配身份等级大于或等于自己的角色")
        }
    }

    companion object {
        /** 无角色用户的等级：低于任何可配置角色 */
        const val NO_ROLE_LEVEL = 9999
    }
}