package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 商品货号含税成本及唯品会底价（product_msn_price）
 *
 * 以货号（款号 + 色号）为唯一维度：一个货号至多一条记录；
 * 底价可为空（表示暂无底价），含税成本与底价均按货号（msn）维护。
 */
@TableName("product_msn_price")
data class ProductMsnPriceEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 款号 */
    var osn: String = "",

    /** 货号（款号 + 色号） */
    var msn: String = "",

    /** 色号 / 颜色 */
    var color: String = "",

    /** 含税成本 */
    @TableField("cost_price")
    var costPrice: BigDecimal? = null,

    /** 唯品会底价，可为空 */
    @TableField("floor_price")
    var floorPrice: BigDecimal? = null,

    @TableField("create_time")
    var createTime: LocalDateTime? = null,

    @TableField("update_time")
    var updateTime: LocalDateTime? = null,

    /** 操作人 */
    var creator: String = "system"
) : Serializable
