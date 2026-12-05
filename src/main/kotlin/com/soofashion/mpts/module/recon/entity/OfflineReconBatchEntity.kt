package com.soofashion.mpts.module.recon.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 线下业务对账批次：一个账期（YYYY-MM）对应一份原始表 + 平台账单。
 * 同一账期重复导入时覆盖旧批次。
 */
@TableName("offline_recon_batch")
data class OfflineReconBatchEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 账期 YYYY-MM */
    var period: String = "",

    var batchName: String = "",

    /** COMPLETED / FAILED */
    var status: String = "COMPLETED",

    var rawFileName: String = "",
    var tmallFileName: String = "",
    var vipFileName: String = "",
    var manualFileName: String = "",

    var rawCount: Int = 0,
    var manualCount: Int = 0,
    var matchedCount: Int = 0,
    var unmatchedCount: Int = 0,
    var refundCount: Int = 0,
    var excludedCount: Int = 0,

    var payableTotal: BigDecimal = BigDecimal.ZERO,
    var paidTotal: BigDecimal = BigDecimal.ZERO,
    var refundTotal: BigDecimal = BigDecimal.ZERO,
    var finalPaidTotal: BigDecimal = BigDecimal.ZERO,
    var commissionTotal: BigDecimal = BigDecimal.ZERO,

    var errorMessage: String? = null,

    var createdBy: String = "",
    var createTime: LocalDateTime? = null,
    var updateTime: LocalDateTime? = null
) : Serializable
