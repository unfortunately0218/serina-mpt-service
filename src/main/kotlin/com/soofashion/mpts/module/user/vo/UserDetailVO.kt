package com.soofashion.mpts.module.user.vo

import com.soofashion.mpts.module.user.service.RoleHierarchyService
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 用户详情 VO（含角色ID与角色码）
 */
data class UserDetailVO(
    val id: Long,
    val username: String,
    val nickname: String? = null,
    val phone: String? = null,
    val email: String? = null,
    val enabled: Int = 1,
    val createTime: LocalDateTime? = null,
    val updateTime: LocalDateTime? = null,
    /** 角色ID列表 */
    val roleIds: List<Long> = emptyList(),
    /** 角色码列表 */
    val roleCodes: List<String> = emptyList(),
    /** 有效身份等级（多角色取最高权限，0 最高） */
    val roleLevel: Int = RoleHierarchyService.NO_ROLE_LEVEL
) : Serializable
