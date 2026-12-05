package com.soofashion.mpts.module.compass.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal

/**
 * 监控批次内的款式快照（款号粒度，由货号明细按统计区间聚合）。
 * 自动标签写在 auto_tags（逗号分隔）；手动标签存 compass_monitor_style_tag。
 */
@TableName("compass_monitor_style")
data class CompassMonitorStyleEntity(

    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    var batchId: Long = 0,

    var osn: String = "",

    var styleName: String = "",

    var imageUrl: String? = null,

    var categoryId: String? = null,

    var categoryName: String = "未分类",

    var msnCount: Int = 0,

    var activeDays: Int = 0,

    var exposureUv: Long = 0,

    var detailUv: Long = 0,

    var favoriteCount: Long = 0,

    var cartUv: Long = 0,

    /** 收藏人数 + 加购UV */
    var favCartCount: Long = 0,

    var salesQty: Int = 0,

    var salesAmount: BigDecimal = BigDecimal.ZERO,

    /** 点击率（百分比，商详UV/曝光UV*100） */
    var clickRate: BigDecimal = BigDecimal.ZERO,

    /** 日均销量（按款式有数据的天数） */
    var dailySales: BigDecimal = BigDecimal.ZERO,

    /** 日均曝光 / 品类日均平均曝光 */
    var exposureRatio: BigDecimal = BigDecimal.ZERO,

    /** 日均收藏加购 / 品类日均平均收藏加购 */
    var favCartRatio: BigDecimal = BigDecimal.ZERO,

    /** 自动标签，逗号分隔 */
    var autoTags: String = ""
) : Serializable
