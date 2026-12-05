package com.soofashion.mpts.module.compass.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 罗盘货号首次上架时间（compass_msn_shelf）。
 *
 * 来源是罗盘导出表的「首次上架时间」列，而不是罗盘首次产生销售数据的日期。
 * 同一货号可能对应多个商品ID（重新上架），入库取最小值。
 */
@TableName("compass_msn_shelf")
data class CompassMsnShelfEntity(

    @TableId(type = IdType.INPUT)
    var msn: String = "",

    var firstShelfTime: LocalDateTime = LocalDateTime.now(),

    var batchNo: String = "",

    var updatedAt: LocalDateTime? = null
) : Serializable
