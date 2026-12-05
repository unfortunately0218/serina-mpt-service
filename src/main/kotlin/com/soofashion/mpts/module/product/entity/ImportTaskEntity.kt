package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

@TableName("import_task")
data class ImportTaskEntity(
    @TableId(type = IdType.AUTO)
    val id: Long? = null,

    @TableField("task_type")
    val taskType: String = "",

    @TableField("status")
    val status: String = "PENDING",

    @TableField("storage_key")
    val storageKey: String = "",

    @TableField("file_name")
    val fileName: String = "",

    /** 提交参数（提交人、文件 key 列表、附加参数），供异步 worker 还原上下文 */
    @TableField("payload_json")
    val payloadJson: String? = null,

    @TableField("result_json")
    val resultJson: String? = null,

    @TableField("error_message")
    val errorMessage: String? = null,

    @TableField("created_by")
    val createdBy: String = "",

    @TableField("create_time")
    val createTime: LocalDateTime? = null,

    @TableField("update_time")
    val updateTime: LocalDateTime? = null
) : Serializable
