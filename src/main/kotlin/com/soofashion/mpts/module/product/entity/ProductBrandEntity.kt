package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 品牌档案：品牌名称与品牌SN绑定，商品只能引用已维护的品牌
 */
@TableName("product_brand")
data class ProductBrandEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 品牌SN（唯一，创建后不可修改） */
    var brandSn: String = "",

    /** 品牌名称（由品牌SN唯一确定） */
    var brandName: String = "",

    /** 备注 */
    var remark: String = "",

    var createTime: LocalDateTime? = null,

    var updateTime: LocalDateTime? = null
) : Serializable
