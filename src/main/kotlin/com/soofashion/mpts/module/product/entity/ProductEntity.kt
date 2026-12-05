package com.soofashion.mpts.module.product.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import com.soofashion.mpts.module.product.dao.TagsTypeHandler
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 数据库实体：product 表（商品）
 *
 * 一个商品 = 一个款（osn），颜色/尺码规格在 SKU（product_sku）维度维护。
 */
@TableName("product", autoResultMap = true)
data class ProductEntity(

    /** 商品ID */
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 商品编码（业务唯一，历史数据为货号级商品ID） */
    @TableField("product_code")
    var productCode: String = "",

    /** SPU-ID（P_SPU，款级） */
    @TableField("spu_id")
    var spuId: String? = null,

    /** 商品名称 */
    var name: String = "",

    /** 款号（唯一） */
    var osn: String = "",

    /** 主货号 */
    var msn: String? = null,

    /** 三级品类 */
    var category: String = "",

    /** 品牌SN */
    @TableField("brand_sn")
    var brandSn: String = "",

    /** 品牌名称 */
    @TableField("brand_name")
    var brandName: String = "",

    /** 供应商 */
    var supplier: String = "",

    /** 供应商编码 */
    @TableField("supplier_code")
    var supplierCode: String = "",

    /** 市场价 */
    @TableField("market_price")
    var marketPrice: BigDecimal = BigDecimal.ZERO,

    /** 销售价 */
    @TableField("sale_price")
    var salePrice: BigDecimal = BigDecimal.ZERO,

    /** 商品状态(1-上架，0-下架) */
    var status: Int = 1,

    /** 季节 */
    var seasons: String = "",

    /** 商品标签（数据库存 JSON 数组，如 ["新品","热卖"]） */
    @TableField(typeHandler = TagsTypeHandler::class)
    var tags: List<String> = emptyList(),

    /** 是否可补货（款维度，默认可补） */
    @TableField("replenishable")
    var replenishable: Boolean = true,

    /** 货期天数（款维度，默认 10 天；断货预估按此判断即将断货） */
    @TableField("lead_time_days")
    var leadTimeDays: Int = 10,

    /** 补货起订量（款维度，默认 1） */
    @TableField("replenish_moq")
    var replenishMoq: Int = 0,

    /** 创建时间 */
    @TableField("create_time")
    var createTime: LocalDateTime? = null,

    /** 更新时间 */
    @TableField("update_time")
    var updateTime: LocalDateTime? = null,

    /** 创建人 */
    var creator: String? = null
) : Serializable
