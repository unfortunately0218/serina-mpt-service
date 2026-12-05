package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 面料成分证明材料：一款可有多份。
 */
@TableName("product_qualification_fabric")
data class ProductQualificationFabricEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    var osn: String = "",

    @TableField("storage_key")
    var storageKey: String = "",

    @TableField("file_name")
    var fileName: String = "",

    @TableField("file_size")
    var fileSize: Long = 0,

    @TableField("content_type")
    var contentType: String = "",

    @TableField("create_time")
    var createTime: LocalDateTime? = null,

    var creator: String? = null
) : Serializable
