package com.soofashion.mpts.module.ecommerce.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 店铺年度目标：店铺 + 年份唯一，与月度目标相互独立。
 */
@TableName("ecommerce_shop_year_target")
data class EcommerceShopYearTargetEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 店铺唯一键，格式 平台|代号 */
    var shopKey: String = "",

    /** 目标年份，如 2026 */
    var targetYear: Int = 0,

    /** 销售额目标 */
    var targetAmount: BigDecimal? = null,

    var createdAt: LocalDateTime? = null,
    var updatedAt: LocalDateTime? = null
) : Serializable