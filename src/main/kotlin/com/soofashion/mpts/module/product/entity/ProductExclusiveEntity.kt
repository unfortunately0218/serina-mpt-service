package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 商品独占款（product_exclusive）
 *
 * 一个款全局只有一条：一个款只能有一个独占标签。
 */
@TableName("product_exclusive")
data class ProductExclusiveEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 款号 */
    var osn: String = "",

    /** 平台名称（系统预设） */
    var platform: String = "",

    /** 设置人账号 */
    var creator: String = "",

    @TableField("create_time")
    var createTime: LocalDateTime? = null,

    @TableField("update_time")
    var updateTime: LocalDateTime? = null
) : Serializable
