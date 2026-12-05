package com.soofashion.mpts.module.ecommerce.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 自定义店铺：平台 + 代号唯一，内置平台店铺由各平台数据派生，不落此表。
 */
@TableName("ecommerce_custom_shop")
data class EcommerceCustomShopEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 平台代码，如 vip / tmall / pdd / aikucun / douyin */
    var platform: String = "",

    /** 店铺名称 */
    var shopName: String = "",

    /** 店铺代号 */
    var shopCode: String = "",

    var createdAt: LocalDateTime? = null,
    var updatedAt: LocalDateTime? = null
) : Serializable
