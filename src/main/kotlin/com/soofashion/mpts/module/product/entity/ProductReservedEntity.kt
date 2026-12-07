package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 商品保留款（product_reserved）
 *
 * 一个款可有多条（不同用户各一条），同一用户对同一款只有一条。
 */
@TableName("product_reserved")
data class ProductReservedEntity(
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
