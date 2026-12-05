package com.soofashion.mpts.module.ecommerce.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 店铺月度目标：店铺 + 月份唯一，内置店铺与自定义店铺共用。
 */
@TableName("ecommerce_shop_target")
data class EcommerceShopTargetEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 店铺唯一键，格式 平台|代号 */
    var shopKey: String = "",

    /** 目标月份，格式 yyyy-MM */
    var targetMonth: String = "",

    /** 销售额目标 */
    var targetAmount: BigDecimal? = null,

    /** 销售量目标 */
    var targetQty: Int? = null,

    var createdAt: LocalDateTime? = null,
    var updatedAt: LocalDateTime? = null
) : Serializable
