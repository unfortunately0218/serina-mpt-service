package com.soofashion.mpts.module.order.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 数据库实体：biz_order 订单主表
 *
 * 状态机：10 待支付 -> 20 待发货(已付) -> 30 待收货(已发货) -> 40 已完成；
 * 10 可取消为 50 已取消；已支付可关闭为 60 已关闭。
 */
@TableName("biz_order")
data class BizOrderEntity(

    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 订单号(唯一) */
    var orderNo: String = "",

    /** 买家用户ID */
    var buyerUserId: Long = 0,

    /** 买家用户名(快照) */
    var buyerUsername: String? = null,

    /** 收货人姓名(快照) */
    var receiverName: String = "",

    /** 收货人手机号(快照) */
    var receiverPhone: String = "",

    /** 收货地址(快照) */
    var receiverAddress: String = "",

    /** 订单总金额(明细小计之和) */
    var totalAmount: BigDecimal = BigDecimal.ZERO,

    /** 运费 */
    var freight: BigDecimal = BigDecimal.ZERO,

    /** 应付金额(=totalAmount+freight) */
    var payAmount: BigDecimal = BigDecimal.ZERO,

    /** 状态：10待支付 20待发货 30待收货 40已完成 50已取消 60已关闭 */
    var status: Int = 10,

    /** 支付渠道 */
    var payChannel: String? = null,

    /** 支付流水号 */
    var payTransactionNo: String? = null,

    /** 支付时间 */
    var payTime: LocalDateTime? = null,

    /** 物流公司 */
    var shipCompany: String? = null,

    /** 物流单号 */
    var shipTrackingNo: String? = null,

    /** 发货时间 */
    var shipTime: LocalDateTime? = null,

    /** 确认收货时间 */
    var confirmTime: LocalDateTime? = null,

    /** 取消时间 */
    var cancelTime: LocalDateTime? = null,

    /** 取消原因 */
    var cancelReason: String? = null,

    /** 关闭时间 */
    var closeTime: LocalDateTime? = null,

    /** 关闭原因 */
    var closeReason: String? = null,

    /** 买家备注 */
    var remark: String? = null,

    /** 幂等号(同一买家下唯一) */
    var idempotencyKey: String? = null,

    @TableField("create_time")
    var createTime: LocalDateTime? = null,

    @TableField("update_time")
    var updateTime: LocalDateTime? = null
) : Serializable
