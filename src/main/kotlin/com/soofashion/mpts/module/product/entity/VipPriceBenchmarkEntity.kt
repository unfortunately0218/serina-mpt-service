package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 唯品会平台对标价（vip_price_benchmark）
 *
 * 平台导出文件为货号维度、一行一个货号，文件里不带价格等级；
 * 文件中的「对标价系数」是上一次活动使用的系数，只做记录，价格等级由本系统价格体系维护。
 */
@TableName("vip_price_benchmark")
data class VipPriceBenchmarkEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 货号 */
    var msn: String = "",

    /** 款号 */
    var osn: String = "",

    /** 价格等级：1日常活动 2黄金等级 3白金等级 4超白金new 5特批活动（平台文件不提供，可空） */
    var level: Int? = null,

    /** 平台对标价系数 */
    var coefficient: BigDecimal? = null,

    /** 平台对标价 */
    @TableField("benchmark_price")
    var benchmarkPrice: BigDecimal? = null,

    @TableField("hist_market_price")
    var histMarketPrice: BigDecimal? = null,

    @TableField("hist_vip_price")
    var histVipPrice: BigDecimal? = null,

    @TableField("hist_low_price")
    var histLowPrice: BigDecimal? = null,

    @TableField("hist_low_time")
    var histLowTime: LocalDateTime? = null,

    /** 单品活动ID */
    @TableField("activity_id")
    var activityId: String = "",

    /** 单品活动名称 */
    @TableField("activity_name")
    var activityName: String = "",

    /** 单品活动开始时间 */
    @TableField("activity_start_time")
    var activityStartTime: LocalDateTime? = null,

    /** 单品活动结束时间 */
    @TableField("activity_end_time")
    var activityEndTime: LocalDateTime? = null,

    /** 单品活动规划类型 */
    @TableField("activity_type")
    var activityType: String = "",

    /** 导入文件名 */
    @TableField("source_file")
    var sourceFile: String = "",

    @TableField("create_time")
    var createTime: LocalDateTime? = null,

    @TableField("update_time")
    var updateTime: LocalDateTime? = null,

    var creator: String = "system"
) : Serializable
