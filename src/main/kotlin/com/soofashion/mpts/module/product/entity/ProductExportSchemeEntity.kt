package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 导出方案：保存用户勾选的导出维度，按导出类型区分（当前仅货盘表 OFFERING）
 */
@TableName("product_export_scheme")
data class ProductExportSchemeEntity(
    @TableId(type = IdType.AUTO)
    val id: Long? = null,

    @TableField("name")
    val name: String = "",

    @TableField("export_type")
    val exportType: String = "OFFERING",

    /** 维度 key 的 JSON 数组，顺序即导出列顺序 */
    @TableField("fields_json")
    val fieldsJson: String = "[]",

    @TableField("is_default")
    val isDefault: Boolean = false,

    @TableField("created_by")
    val createdBy: String = "",

    @TableField("create_time")
    val createTime: LocalDateTime? = null,

    @TableField("update_time")
    val updateTime: LocalDateTime? = null
) : Serializable
