package com.soofashion.mpts.module.ecommerce.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 电商店铺排序：按店铺唯一键记录排序值，越小越靠前；未记录的店铺排在已设置排序的店铺之后。
 */
@TableName("ecommerce_shop_sort")
data class EcommerceShopSortEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 店铺唯一键：平台|代号 */
    var shopKey: String = "",

    var sortOrder: Int = 0,

    var createdAt: LocalDateTime? = null,
    var updatedAt: LocalDateTime? = null
) : Serializable
