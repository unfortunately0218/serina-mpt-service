package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 款级商品资质设置：是否需要上传面料成分证明。
 * 无记录视为不需要。
 */
@TableName("product_qualification")
data class ProductQualificationEntity(
    @TableId
    var osn: String = "",

    @TableField("fabric_proof_required")
    var fabricProofRequired: Int = 0,

    @TableField("update_time")
    var updateTime: LocalDateTime? = null,

    var creator: String? = null
) : Serializable
