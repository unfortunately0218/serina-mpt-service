package com.soofashion.mpts.module.compass.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 数据库实体：compass_sku_sales（罗盘「货号粒度销售明细」）
 *
 * 粒度 = (stat_date 统计日期, product_id 商品ID)，唯一；跨天不去重，同一商品不同统计日期各保留一行。
 * 货号不是唯一键：同一 msn 可能对应多个商品ID（重新上架等），同一天会各占一行。
 */
@TableName("compass_sku_sales")
data class CompassSkuSalesEntity(

    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 统计日期 yyyy-MM-dd */
    var statDate: LocalDate = LocalDate.now(),

    /** 平台商品ID（商品ID） */
    var productId: String = "",

    /** 商品名称 */
    var productName: String = "",

    /** 货号 msn */
    var msn: String = "",

    /** 款号 osn */
    var osn: String = "",

    /** P_SPU_ID */
    var spuId: String? = null,

    /** 商品图片URL */
    var imageUrl: String? = null,

    /** 货品类型（逗号分隔标签，可空） */
    var goodsType: String? = null,

    /** 商品状态（由上架商品导出，默认上架） */
    var productStatus: String = "上架",

    /** 三级分类Id */
    var categoryId: String? = null,

    /** 三级分类名称（监控的品类口径） */
    var categoryName: String? = null,

    /** 品牌SN */
    var brandSn: String? = null,

    /** 品牌名称 */
    var brandName: String? = null,

    /** 商详UV */
    var detailUv: Int = 0,

    /** 曝光UV */
    var exposureUv: Int = 0,

    /** 收藏人数 */
    var favoriteCount: Int = 0,

    /** 加购UV（加购用户数） */
    var cartUv: Int = 0,

    /** 兴趣人数 */
    var interestCount: Int = 0,

    /** 销售额 */
    var salesAmount: BigDecimal = BigDecimal.ZERO,

    /** 销售量 */
    var salesQty: Int = 0,

    /** 拒退数量 */
    var rejectQty: Int = 0,

    /** 拒退金额 */
    var rejectAmount: BigDecimal = BigDecimal.ZERO,

    /** 客户数 */
    var customerCount: Int = 0,

    /** 品牌新客数 */
    var brandNewCustomerCount: Int = 0,

    /** 在售库存（可能为 -1，按原值存） */
    var onSaleStock: Int = 0,

    /** 商品链接 */
    var productLink: String? = null,

    /** 导入批次号 */
    var batchNo: String = "",

    /** 导入时间 */
    var importedAt: LocalDateTime = LocalDateTime.now(),

    /** 导入人 */
    var importedBy: String = "",

    /**
     * 首次上架时间（非表字段）：取罗盘导出的「首次上架时间」(compass_msn_shelf)，
     * 老数据没有该字段时回退到最早统计日期。
     */
    @TableField(exist = false)
    var firstListedDate: LocalDate? = null
) : Serializable
