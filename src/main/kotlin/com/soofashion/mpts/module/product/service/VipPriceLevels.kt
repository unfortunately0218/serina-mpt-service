package com.soofashion.mpts.module.product.service

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 唯品会价格体系等级定义与对标价推算
 *
 * 等级由高到低：特批活动 → 超白金new → 白金等级 → 黄金等级 → 日常活动，等级越高价格越低。
 * 档差要求：黄金等级 vs 日常活动 > 10%，更高等级每上一档再让 5%；
 * 即累计系数 日常 1.00 / 黄金 0.90 / 白金 0.85 / 超白金new 0.80 / 特批 0.75。
 */
object VipPriceLevels {

    const val DAILY = 1
    const val GOLD = 2
    const val PLATINUM = 3
    const val SUPER_PLATINUM = 4
    const val SPECIAL = 5

    /** 含税成本倍率告警下限 */
    val MIN_COST_RATIO: BigDecimal = BigDecimal("1.8")

    /** 唯品会底价倍率告警下限 */
    val MIN_FLOOR_RATIO: BigDecimal = BigDecimal("0.95")

    private val HUNDRED = BigDecimal("100")

    /** 等级名称 */
    val NAMES = mapOf(
        DAILY to "日常活动",
        GOLD to "黄金等级",
        PLATINUM to "白金等级",
        SUPER_PLATINUM to "超白金new",
        SPECIAL to "特批活动"
    )

    /** 相邻两档之间允许的最大比例：日常 -> 黄金 0.90，其余 0.95 */
    fun stepFactor(upperLevel: Int): BigDecimal =
        if (upperLevel == GOLD) BigDecimal("0.90") else BigDecimal("0.95")

    // 注意：平台对标价只认导入的原值，这里不做任何推算（自动计算只作用于价格体系的五档价格）。

    /** 金额统一保留两位（向下取整到分，避免对标价被抬高） */
    fun scale(value: BigDecimal): BigDecimal = value.setScale(2, RoundingMode.DOWN)

    /**
     * 自动计算（档差下调）的结果取整到元，向下取整。
     *
     * 向下是为了保证取整后仍满足档差比例；手工录入的价格不在这里处理。
     */
    fun floorYuan(value: BigDecimal): BigDecimal = value.setScale(0, RoundingMode.DOWN)

    /** 报名表立减金额：平台要求正整数 */
    fun roundYuan(value: BigDecimal): Int = value.setScale(0, RoundingMode.HALF_UP).toInt()

    /** 档差百分比： (上档 - 下档) / 上档 × 100 */
    fun gapPercent(upperPrice: BigDecimal, lowerPrice: BigDecimal): BigDecimal {
        if (upperPrice <= BigDecimal.ZERO) return BigDecimal.ZERO
        return (upperPrice - lowerPrice).multiply(HUNDRED)
            .divide(upperPrice, 2, RoundingMode.HALF_UP)
    }
}
