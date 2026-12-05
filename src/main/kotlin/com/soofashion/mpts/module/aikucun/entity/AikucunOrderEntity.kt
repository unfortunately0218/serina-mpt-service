package com.soofashion.mpts.module.aikucun.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 爱库存订单 aikucun_order（平台订单快照，按 order_no upsert）
 *
 * 平台时间统一使用 order_create_time / payment_time / cutoff_time /
 * complete_time / platform_update_time 等字段，create_time 与 update_time 为本地落库时间。
 */
@TableName("aikucun_order")
data class AikucunOrderEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 爱库存订单号 */
    var orderNo: String = "",

    /** 外部订单号 */
    var outOrderNo: String? = null,

    /** 订单来源 AKC / LIVE_DISTRIBUTION */
    var orderSource: String? = null,

    /** 订单渠道 AKC / DOU_DIAN / SHI_PIN_HAO */
    var orderChannel: String? = null,

    /** 平台状态：1 待发货 / 2 已发货 / 3 已取消 */
    var status: Int = 0,

    /** 销售类型 */
    var saleType: String? = null,

    /** 商品件数 */
    var num: Int = 0,

    /** 订单是否完成 */
    var completed: Boolean = false,

    /** 是否分销订单 */
    var distributionOrder: Boolean? = null,

    var activityId: String? = null,

    var activityName: String? = null,

    var buyerId: String? = null,

    var distributionId: String? = null,

    /** 商品回款价汇总 */
    var settlementPrice: BigDecimal? = null,

    /** 营销后回款价 */
    var settlementPriceAftProm: BigDecimal? = null,

    /** 商品实付金额汇总（不含运费） */
    var realPayAmount: BigDecimal? = null,

    /** 运费汇总 */
    var freightPrice: BigDecimal? = null,

    /** 买家下单备注 */
    var requireMemo: String? = null,

    /** 商家备注 */
    var merchantRemark: String? = null,

    /** 平台下单时间 */
    var orderCreateTime: LocalDateTime? = null,

    var paymentTime: LocalDateTime? = null,

    var cutoffTime: LocalDateTime? = null,

    var completeTime: LocalDateTime? = null,

    /** 平台更新时间（增量拉取依据） */
    var platformUpdateTime: LocalDateTime? = null,

    var lastedDeliverTime: LocalDateTime? = null,

    var appointmentDeliverTime: LocalDateTime? = null,

    var receiverProvince: String? = null,

    var receiverCity: String? = null,

    var receiverDistrict: String? = null,

    /** 详细地址（平台加密） */
    var receiverDetailAddress: String? = null,

    /** 详细地址（脱敏，展示用） */
    var receiverDetailAddressMask: String? = null,

    /** 收货人（平台加密） */
    var receiverName: String? = null,

    /** 收货人（脱敏，展示用） */
    var receiverNameMask: String? = null,

    /** 手机号（平台加密） */
    var receiverMobile: String? = null,

    /** 手机号（脱敏，展示用） */
    var receiverMobileMask: String? = null,

    /** 收货信息是否加密 */
    var encryptFlag: Boolean = false,

    var transferOrder: Int? = null,

    /** 最近一次同步落库时间 */
    var syncTime: LocalDateTime? = null,

    @TableField("create_time")
    var createTime: LocalDateTime? = null,

    @TableField("update_time")
    var updateTime: LocalDateTime? = null,

    // ---------- 非表字段：分页列表展示 ----------

    /** 首个商品名称 */
    @TableField(exist = false)
    var goodsSummary: String? = null,

    /** 商品明细行数 */
    @TableField(exist = false)
    var itemCount: Int? = null
) : Serializable
