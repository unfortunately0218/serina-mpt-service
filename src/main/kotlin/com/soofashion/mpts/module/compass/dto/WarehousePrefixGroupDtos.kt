package com.soofashion.mpts.module.compass.dto

import java.time.LocalDateTime

/** 分仓配置：一个仓库可绑定多个款号前缀 */
data class WarehousePrefixGroupDto(
    val warehouseName: String = "",
    val prefixes: List<String> = emptyList(),
    val remark: String = "",
    /** 主仓为内置仓库，不可新增/删除，仅能修改绑定前缀 */
    val builtin: Boolean = false,
    val updateTime: LocalDateTime? = null
)

/** 分仓保存请求：originalName 为空表示新增 */
data class WarehousePrefixGroupRequest(
    val originalName: String? = null,
    val warehouseName: String = "",
    val prefixes: List<String> = emptyList(),
    val remark: String = ""
)
