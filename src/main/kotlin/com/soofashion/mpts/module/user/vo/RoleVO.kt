package com.soofashion.mpts.module.user.vo

import java.io.Serializable

/**
 * 角色 VO（用户分配角色下拉 / 角色分页共用）
 */
data class RoleVO(
    val id: Long,
    val roleName: String,
    val roleCode: String,
    /** 身份等级：0 最高，数字越大权限越小 */
    val roleLevel: Int = 10,
    val description: String? = null
) : Serializable
