package com.soofashion.mpts.module.payment.entity

import com.baomidou.mybatisplus.annotation.*
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 支付流水 pay_payment_record
 */
@TableName("pay_payment_record")
data class PaymentRecordEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    var orderNo: String = "",

    /** alipay / wechat / mock */
    var channel: String = "",

    /** 渠道侧交易号 */
    var transactionNo: String = "",

    var amount: BigDecimal = BigDecimal.ZERO,

    /** SUCCESS / CLOSED / FAILED / REFUND */
    var status: String = "FAILED",

    var notifyRaw: String? = null,

    @TableField(fill = FieldFill.INSERT)
    var createTime: LocalDateTime? = null,

    @TableField(fill = FieldFill.INSERT_UPDATE)
    var updateTime: LocalDateTime? = null
) : Serializable {
    companion object {
        const val STATUS_SUCCESS = "SUCCESS"
        const val STATUS_CLOSED = "CLOSED"
        const val STATUS_FAILED = "FAILED"
        const val STATUS_REFUND = "REFUND"
    }
}
