package com.soofashion.mpts.module.ecommerce.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 自定义店铺日销数据：店铺 + 日期唯一。
 */
@TableName("ecommerce_shop_daily")
data class EcommerceShopDailyEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 店铺唯一键，格式 平台|代号 */
    var shopKey: String = "",

    /** 统计日期 */
    var statDate: LocalDate? = null,

    /** 销售量 */
    var salesQty: Int? = null,

    /** 销售额 */
    var salesAmount: BigDecimal? = null,

    /** 客户数 */
    var customerCount: Int? = null,

    var createdAt: LocalDateTime? = null,
    var updatedAt: LocalDateTime? = null
) : Serializable
