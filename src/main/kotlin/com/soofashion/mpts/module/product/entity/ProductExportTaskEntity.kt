package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

@TableName("product_export_task")
data class ProductExportTaskEntity(
    @TableId(type = IdType.AUTO)
    val id: Long? = null,

    @TableField("task_type")
    val taskType: String = "",

    @TableField("status")
    val status: String = "PENDING",

    @TableField("file_name")
    val fileName: String = "",

    @TableField("storage_key")
    val storageKey: String? = null,

    @TableField("file_size")
    val fileSize: Long = 0,

    @TableField("item_count")
    val itemCount: Int = 0,

    @TableField("image_count")
    val imageCount: Int = 0,

    @TableField("params_json")
    val paramsJson: String? = null,

    @TableField("error_message")
    val errorMessage: String? = null,

    @TableField("created_by")
    val createdBy: String = "",

    @TableField("create_time")
    val createTime: LocalDateTime? = null,

    @TableField("update_time")
    val updateTime: LocalDateTime? = null,

    /** 运行中进度（内存态，不落库） */
    @TableField(exist = false)
    val progress: Int? = null,

    @TableField(exist = false)
    val progressMessage: String? = null
) : Serializable
