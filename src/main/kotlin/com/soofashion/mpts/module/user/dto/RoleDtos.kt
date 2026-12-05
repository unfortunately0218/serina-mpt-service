package com.soofashion.mpts.module.user.dto

/**
 * 创建角色请求
 */
data class RoleCreateDTO(
    /** 角色名称 */
    var roleName: String = "",
    /** 角色编码（唯一，自动大写并补 ROLE_ 前缀） */
    var roleCode: String = "",
    /** 身份等级：0 最高，数字越大权限越小；必须低于当前登录用户 */
    var roleLevel: Int? = null,
    /** 描述 */
    var description: String? = null
)

/**
 * 更新角色请求
 */
data class RoleUpdateDTO(
    var roleName: String? = null,
    var roleCode: String? = null,
    var roleLevel: Int? = null,
    var description: String? = null
)
