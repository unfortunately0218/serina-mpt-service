package com.soofashion.mpts.module.ecommerce.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 天猫日销数据：统计日期 + 店铺名称为业务唯一键，保存导出表的全部维度。
 */
@TableName("tmall_daily_sales")
data class TmallDailySalesEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 统计日期 */
    var statDate: LocalDate? = null,

    /** 店铺名称 */
    var storeName: String = "",

    /** 访客数 */
    var visitors: Int? = null,

    /** 直播间访客数 */
    var liveVisitors: Int? = null,

    /** 短视频访客数 */
    var shortVideoVisitors: Int? = null,

    /** 图文访客数 */
    var imageTextVisitors: Int? = null,

    /** 店铺页访客数 */
    var shopPageVisitors: Int? = null,

    /** 3D应用访客数 */
    var app3dVisitors: Int? = null,

    /** 无线端访客数 */
    var wirelessVisitors: Int? = null,

    /** PC端访客数 */
    var pcVisitors: Int? = null,

    /** 浏览量 */
    var pageViews: Int? = null,

    /** 无线端浏览量 */
    var wirelessPageViews: Int? = null,

    /** PC端浏览量 */
    var pcPageViews: Int? = null,

    /** 商品访客数 */
    var productVisitors: Int? = null,

    /** 无线端商品访客数 */
    var wirelessProductVisitors: Int? = null,

    /** PC端商品访客数 */
    var pcProductVisitors: Int? = null,

    /** 商品浏览量 */
    var productPageViews: Int? = null,

    /** 无线端商品浏览量 */
    var wirelessProductPageViews: Int? = null,

    /** PC端商品浏览量 */
    var pcProductPageViews: Int? = null,

    /** 平均停留时长 */
    var avgStayDuration: BigDecimal? = null,

    /** 无线端平均停留时长 */
    var wirelessAvgStayDuration: BigDecimal? = null,

    /** PC端平均停留时长 */
    var pcAvgStayDuration: BigDecimal? = null,

    /** 跳失率 */
    var bounceRate: BigDecimal? = null,

    /** 无线端跳失率 */
    var wirelessBounceRate: BigDecimal? = null,

    /** PC端跳失率 */
    var pcBounceRate: BigDecimal? = null,

    /** 商品收藏买家数 */
    var productFavoriteBuyers: Int? = null,

    /** 无线端商品收藏买家数 */
    var wirelessProductFavoriteBuyers: Int? = null,

    /** PC端商品收藏买家数 */
    var pcProductFavoriteBuyers: Int? = null,

    /** 商品收藏次数 */
    var productFavoriteCount: Int? = null,

    /** 无线端商品收藏次数 */
    var wirelessProductFavoriteCount: Int? = null,

    /** PC端商品收藏次数 */
    var pcProductFavoriteCount: Int? = null,

    /** 加购人数 */
    var addCartBuyers: Int? = null,

    /** 无线端加购人数 */
    var wirelessAddCartBuyers: Int? = null,

    /** PC端加购人数 */
    var pcAddCartBuyers: Int? = null,

    /** 支付金额 */
    var payAmount: BigDecimal? = null,

    /** 无线端支付金额 */
    var wirelessPayAmount: BigDecimal? = null,

    /** PC端支付金额 */
    var pcPayAmount: BigDecimal? = null,

    /** 支付买家数 */
    var payBuyers: Int? = null,

    /** 无线端支付买家数 */
    var wirelessPayBuyers: Int? = null,

    /** PC端支付买家数 */
    var pcPayBuyers: Int? = null,

    /** 支付子订单数 */
    var paySubOrders: Int? = null,

    /** 无线端支付子订单数 */
    var wirelessPaySubOrders: Int? = null,

    /** PC端支付子订单数 */
    var pcPaySubOrders: Int? = null,

    /** 支付件数 */
    var payItems: Int? = null,

    /** 无线端支付件数 */
    var wirelessPayItems: Int? = null,

    /** PC端支付件数 */
    var pcPayItems: Int? = null,

    /** 下单金额 */
    var orderAmount: BigDecimal? = null,

    /** 无线端下单金额 */
    var wirelessOrderAmount: BigDecimal? = null,

    /** PC端下单金额 */
    var pcOrderAmount: BigDecimal? = null,

    /** 下单买家数 */
    var orderBuyers: Int? = null,

    /** 无线端下单买家数 */
    var wirelessOrderBuyers: Int? = null,

    /** PC端下单买家数 */
    var pcOrderBuyers: Int? = null,

    /** 下单件数 */
    var orderItems: Int? = null,

    /** 无线端下单件数 */
    var wirelessOrderItems: Int? = null,

    /** PC端下单件数 */
    var pcOrderItems: Int? = null,

    /** 人均浏览量 */
    var viewsPerVisitor: BigDecimal? = null,

    /** 无线端人均浏览量 */
    var wirelessViewsPerVisitor: BigDecimal? = null,

    /** PC端人均浏览量 */
    var pcViewsPerVisitor: BigDecimal? = null,

    /** 下单转化率 */
    var orderConversionRate: BigDecimal? = null,

    /** 无线端下单转化率 */
    var wirelessOrderConversionRate: BigDecimal? = null,

    /** PC端下单转化率 */
    var pcOrderConversionRate: BigDecimal? = null,

    /** 支付转化率 */
    var payConversionRate: BigDecimal? = null,

    /** 无线端支付转化率 */
    var wirelessPayConversionRate: BigDecimal? = null,

    /** PC端支付转化率 */
    var pcPayConversionRate: BigDecimal? = null,

    /** 客单价 */
    var avgOrderValue: BigDecimal? = null,

    /** 无线端客单价 */
    var wirelessAvgOrderValue: BigDecimal? = null,

    /** PC端客单价 */
    var pcAvgOrderValue: BigDecimal? = null,

    /** UV价值 */
    var uvValue: BigDecimal? = null,

    /** 无线端UV价值 */
    var wirelessUvValue: BigDecimal? = null,

    /** PC端UV价值 */
    var pcUvValue: BigDecimal? = null,

    /** 老访客数 */
    var oldVisitors: Int? = null,

    /** 无线端老访客数 */
    var wirelessOldVisitors: Int? = null,

    /** PC端老访客数 */
    var pcOldVisitors: Int? = null,

    /** 新访客数 */
    var newVisitors: Int? = null,

    /** 无线端新访客数 */
    var wirelessNewVisitors: Int? = null,

    /** PC端新访客数 */
    var pcNewVisitors: Int? = null,

    /** 加购件数 */
    var addCartItems: Int? = null,

    /** 无线端加购件数 */
    var wirelessAddCartItems: Int? = null,

    /** PC端加购件数 */
    var pcAddCartItems: Int? = null,

    /** 支付新买家数 */
    var payNewBuyers: Int? = null,

    /** 支付老买家数 */
    var payOldBuyers: Int? = null,

    /** 无线端支付老买家数 */
    var wirelessPayOldBuyers: Int? = null,

    /** PC端支付老买家数 */
    var pcPayOldBuyers: Int? = null,

    /** 老买家支付金额 */
    var payOldBuyerAmount: BigDecimal? = null,

    /** 全站推广花费 */
    var sitePromotionCost: BigDecimal? = null,

    /** 关键词推广花费 */
    var keywordPromotionCost: BigDecimal? = null,

    /** 精准人群推广花费 */
    var precisionCrowdCost: BigDecimal? = null,

    /** 智能场景花费 */
    var smartSceneCost: BigDecimal? = null,

    /** 淘宝客佣金 */
    var taobaoCommission: BigDecimal? = null,

    /** 成功退款金额 */
    var refundAmount: BigDecimal? = null,

    /** 评价数 */
    var reviewCount: Int? = null,

    /** 有图评价数 */
    var imageReviewCount: Int? = null,

    /** 正面评价数 */
    var positiveReviewCount: Int? = null,

    /** 负面评价数 */
    var negativeReviewCount: Int? = null,

    /** 老买家正面评价数 */
    var oldBuyerPositiveReviewCount: Int? = null,

    /** 老买家负面评价数 */
    var oldBuyerNegativeReviewCount: Int? = null,

    /** 支付父订单数 */
    var payParentOrders: Int? = null,

    /** 揽收包裹数 */
    var collectedPackages: Int? = null,

    /** 发货包裹数 */
    var shippedPackages: Int? = null,

    /** 派送包裹数 */
    var deliveringPackages: Int? = null,

    /** 签收成功包裹数 */
    var signedPackages: Int? = null,

    /** 平均支付_签收时长(秒) */
    var avgPaySignDuration: BigDecimal? = null,

    /** 描述相符评分 */
    var descriptionScore: BigDecimal? = null,

    /** 物流服务评分 */
    var logisticsScore: BigDecimal? = null,

    /** 服务态度评分 */
    var serviceScore: BigDecimal? = null,

    /** 下单-支付转化率 */
    var orderPayConversionRate: BigDecimal? = null,

    /** 无线端下单-支付转化率 */
    var wirelessOrderPayConversionRate: BigDecimal? = null,

    /** PC端下单-支付转化率 */
    var pcOrderPayConversionRate: BigDecimal? = null,

    /** 支付商品数 */
    var payProductCount: Int? = null,

    /** 无线端支付商品数 */
    var wirelessPayProductCount: Int? = null,

    /** PC端支付商品数 */
    var pcPayProductCount: Int? = null,

    /** 关注店铺人数 */
    var shopFollowers: Int? = null,

    /** 无线端关注店铺人数 */
    var wirelessShopFollowers: Int? = null,

    /** PC端关注店铺人数 */
    var pcShopFollowers: Int? = null,

    /** 会员总数 */
    var memberTotal: Int? = null,

    /** 新增会员数 */
    var newMemberCount: Int? = null,

    /** 活跃会员数 */
    var activeMemberCount: Int? = null,

    /** 会员成交金额 */
    var memberPayAmount: BigDecimal? = null,

    /** 会员成交人数 */
    var memberPayBuyers: Int? = null,

    var createdAt: LocalDateTime? = null,
    var updatedAt: LocalDateTime? = null
) : Serializable
