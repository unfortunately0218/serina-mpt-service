package com.soofashion.mpts.module.recon.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 线下门店提成配置：店长姓名 + 提成比例（基于最终实付金额）。
 */
@TableName("offline_recon_store")
data class OfflineReconStoreEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    var storeName: String = "",
    var managerName: String = "",

    /** 提成比例（0~2），未配置时取默认 0.05，可在门店提成页调整 */
    var commissionRate: BigDecimal = DEFAULT_COMMISSION_RATE,

    var remark: String = "",
    var createTime: LocalDateTime? = null,
    var updateTime: LocalDateTime? = null
) : Serializable {

    companion object {
        /** 默认提成比例：最终实付金额的 5% */
        val DEFAULT_COMMISSION_RATE: BigDecimal = BigDecimal("0.05")
    }
}
