package com.soofashion.mpts.module.user.vo

/** 个人菜单显示设置：当前账号可管理的菜单原始行 */
data class UserMenuOptionRow(
    val id: Long,
    val parentId: Long,
    val name: String,
    val path: String?
)
