package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.FieldStrategy
import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 唯品会价格体系（vip_price_plan）：货号维度维护五档价格，空值表示不参加该等级活动
 */
@TableName("vip_price_plan")
data class VipPricePlanEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 货号 */
    var msn: String = "",

    /** 款号 */
    var osn: String = "",

    /** 日常活动价 */
    @TableField(value = "daily_price", updateStrategy = FieldStrategy.ALWAYS)
    var dailyPrice: BigDecimal? = null,

    /** 黄金等级价 */
    @TableField(value = "gold_price", updateStrategy = FieldStrategy.ALWAYS)
    var goldPrice: BigDecimal? = null,

    /** 白金等级价 */
    @TableField(value = "platinum_price", updateStrategy = FieldStrategy.ALWAYS)
    var platinumPrice: BigDecimal? = null,

    /** 超白金new价 */
    @TableField(value = "super_platinum_price", updateStrategy = FieldStrategy.ALWAYS)
    var superPlatinumPrice: BigDecimal? = null,

    /** 特批活动价 */
    @TableField(value = "special_price", updateStrategy = FieldStrategy.ALWAYS)
    var specialPrice: BigDecimal? = null,

    var remark: String = "",

    @TableField("create_time")
    var createTime: LocalDateTime? = null,

    @TableField("update_time")
    var updateTime: LocalDateTime? = null,

    var creator: String = "system"
) : Serializable {

    /** 按等级读取价格：1日常 2黄金 3白金 4超白金new 5特批 */
    fun priceOf(level: Int): BigDecimal? = when (level) {
        1 -> dailyPrice
        2 -> goldPrice
        3 -> platinumPrice
        4 -> superPlatinumPrice
        5 -> specialPrice
        else -> null
    }

    /** 按等级写入价格 */
    fun setPriceOf(level: Int, value: BigDecimal?) {
        when (level) {
            1 -> dailyPrice = value
            2 -> goldPrice = value
            3 -> platinumPrice = value
            4 -> superPlatinumPrice = value
            5 -> specialPrice = value
        }
    }
}
