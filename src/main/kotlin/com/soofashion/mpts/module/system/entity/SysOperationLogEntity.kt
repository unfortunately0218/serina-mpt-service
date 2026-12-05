package com.soofashion.mpts.module.system.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.time.LocalDateTime

@TableName("sys_operation_log")
data class SysOperationLogEntity(
    @TableId(type = IdType.AUTO)
    val id: Long? = null,
    val userId: Long? = null,
    val username: String? = null,
    val module: String,
    val action: String,
    val logType: String = "OPERATION",
    val requestMethod: String? = null,
    val requestUri: String? = null,
    val controllerMethod: String? = null,
    val params: String? = null,
    val ip: String? = null,
    val userAgent: String? = null,
    val status: Int = 1,
    val errorMsg: String? = null,
    val durationMs: Long = 0,
    val createTime: LocalDateTime? = null
)
