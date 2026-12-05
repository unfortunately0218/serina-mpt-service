package com.soofashion.mpts.module.ecommerce.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 内置店铺代号覆盖：内置店铺仍由平台数据派生，仅代号可在此覆盖。
 * base_key 为派生出的原始唯一键，用于在平台数据变化后仍能找回覆盖记录。
 */
@TableName("ecommerce_builtin_shop_code")
data class EcommerceBuiltinShopCodeEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 内置店铺原始唯一键，如 vip|main、tmall|店铺名、pdd */
    var baseKey: String = "",

    /** 覆盖后的店铺代号 */
    var shopCode: String = "",

    var createdAt: LocalDateTime? = null,
    var updatedAt: LocalDateTime? = null
) : Serializable
