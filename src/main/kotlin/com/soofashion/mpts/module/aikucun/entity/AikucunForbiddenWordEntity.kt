package com.soofashion.mpts.module.aikucun.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/** 爱库存违禁词 aikucun_forbidden_word */
@TableName("aikucun_forbidden_word")
data class AikucunForbiddenWordEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 违禁词 */
    var word: String = "",

    /** 分类（极限词/医疗词/促销词等，可空） */
    var category: String = "",

    /** 备注 */
    var remark: String = "",

    /** 是否启用 */
    var enabled: Boolean = true,

    @TableField("create_time")
    var createTime: LocalDateTime? = null,

    @TableField("update_time")
    var updateTime: LocalDateTime? = null
) : Serializable
