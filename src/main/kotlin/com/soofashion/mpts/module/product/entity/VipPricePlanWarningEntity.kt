package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime
import com.fasterxml.jackson.annotation.JsonFormat

/**
 * 数据库实体：vip_price_plan_warning（价格体系警示）
 *
 * 警示在每次编辑/导入价格体系时重算并落库，列表只读不动态计算；用户可在列表里删除某条警示。
 */
@TableName("vip_price_plan_warning")
data class VipPricePlanWarningEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 货号 */
    var msn: String = "",

    /** 款号 */
    var osn: String = "",

    /** 警示编码：OVER_BENCHMARK / GAP / COST_RATIO / FLOOR_RATIO / STYLE_DIFF */
    var code: String = "",

    /** 警示说明 */
    var detail: String = "",

    /** 涉及等级（逗号分隔，如 "2,3"） */
    var levels: String = "",

    @TableField("create_time")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    var createTime: LocalDateTime? = null,

    var creator: String = "system"
) : Serializable
