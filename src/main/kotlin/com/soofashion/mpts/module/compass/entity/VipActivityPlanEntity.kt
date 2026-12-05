package com.soofashion.mpts.module.compass.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 唯品会活动计划（一行 = 一个子计划）。
 * 主计划字段在 Excel 中为合并单元格，导入时向下填充。
 * 备注 remark 可单独编辑，重复导入不会覆盖。
 */
@TableName("vip_activity_plan")
data class VipActivityPlanEntity(

    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    var mainPlanId: String = "",

    var mainPlanName: String = "",

    var activityDesc: String? = null,

    /** 导入行的幂等键；手工新增/编辑时必填 */
    var subPlanId: String? = null,

    var subPlanName: String = "",

    /** 价格等级（活动等级），如：超白金new / 白金等级 / 黄金等级 / 特批活动；"-" 表示未分级 */
    var priceLevel: String = "",

    /** 活动类型，如：快抢活动 / 专享价 / 优享降 / 闪降红包 / 折扣券 / 品牌券 */
    var activityType: String = "",

    /** 活动开始时间，精确到时分秒 */
    var startDate: LocalDateTime? = null,

    /** 活动结束时间，精确到时分秒 */
    var endDate: LocalDateTime? = null,

    var remark: String = "",

    /** IMPORT / MANUAL */
    var source: String = "IMPORT",

    var createTime: LocalDateTime? = null,

    var updateTime: LocalDateTime? = null
) : Serializable