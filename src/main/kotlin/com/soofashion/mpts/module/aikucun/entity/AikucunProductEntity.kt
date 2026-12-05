package com.soofashion.mpts.module.aikucun.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 爱库存平台商品 aikucun_product（与本地商品表 product 相互独立）。
 */
@TableName("aikucun_product")
data class AikucunProductEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 平台商品ID */
    var itemCode: String = "",

    /** 商家款号 */
    var merStyleNo: String? = null,

    var prodName: String? = null,

    var subName: String? = null,

    var brandId: String? = null,

    var brandName: String? = null,

    /** 叶子类目编码 */
    var categoryCode: String? = null,

    /** 三级类目名称 */
    var categoryName: String? = null,

    var firstCategoryName: String? = null,

    var secondCategoryName: String? = null,

    /** 商品类型编码，逗号分隔 */
    var productTypeCodes: String? = null,

    /** 商品轮播图原始 JSON */
    var mainPics: String? = null,

    var prodUnit: String? = null,

    var shelfStatus: Int? = null,

    var auditStatus: Int? = null,

    var auditRemark: String? = null,

    var merchantCode: String? = null,

    var merchantName: String? = null,

    var merchantProductNo: String? = null,

    var isExchangeGoods: Boolean? = null,

    var sevenDayReturnGoods: Int? = null,

    var platformCreatedTime: LocalDateTime? = null,

    var platformUpdatedTime: LocalDateTime? = null,

    var rawJson: String? = null,

    var syncTime: LocalDateTime? = null
) : Serializable
