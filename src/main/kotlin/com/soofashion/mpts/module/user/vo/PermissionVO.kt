package com.soofashion.mpts.module.user.vo

import java.io.Serializable

data class PermissionTreeNode(
    val id: Long,
    val parentId: Long,
    val name: String,
    val code: String,
    val type: Int?,
    val path: String?,
    val status: Int,
    val children: MutableList<PermissionTreeNode> = mutableListOf()
) : Serializable
