package com.soofashion.mpts.module.user.dto

/**
 * 创建用户请求
 */
data class UserCreateDTO(
    /** 登录用户名（唯一） */
    var username: String = "",
    /** 初始密码（明文，服务端 BCrypt 加密后入库） */
    var password: String = "",
    /** 昵称 */
    var nickname: String? = null,
    /** 手机号 */
    var phone: String? = null,
    /** 邮箱 */
    var email: String? = null,
    /** 状态(1-启用，0-禁用) */
    var enabled: Int = 1,
    /** 角色ID列表 */
    var roleIds: List<Long> = emptyList()
)

/**
 * 更新用户请求（不改密码）
 */
data class UserUpdateDTO(
    var nickname: String? = null,
    var phone: String? = null,
    var email: String? = null,
    var enabled: Int? = null
)

/**
 * 全量替换用户角色请求
 */
data class UserRolesDTO(
    /** 目标角色ID列表（先全删后全增） */
    var roleIds: List<Long> = emptyList()
)
