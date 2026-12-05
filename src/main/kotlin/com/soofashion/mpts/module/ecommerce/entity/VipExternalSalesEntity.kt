package com.soofashion.mpts.module.ecommerce.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 唯品会站外销售明细（第三方货号粒度、按天存储、不跨天合并）。
 *
 * 数据来源：唯品会供应商后台「商品明细 / 第三方货号粒度」导出，
 * 渠道为唯品会站外渠道（抖音小店、唯代购等）。
 */
@TableName("vip_external_sales_detail")
data class VipExternalSalesEntity(
    @TableId(type = IdType.AUTO)
    val id: Long? = null,
    /** 幂等键：stat_date + channel_name + product_id */
    val rowKey: String,
    val statDate: LocalDate,
    val channelName: String,
    val productId: String,
    val msn: String,
    val productName: String? = null,
    val categoryId: String? = null,
    val categoryName: String? = null,
    val salesAmount: BigDecimal = BigDecimal.ZERO,
    val salesQty: Long = 0,
    val customerCount: Long = 0,
    val netSalesAmount: BigDecimal = BigDecimal.ZERO,
    val netSalesQty: Long = 0,
    val returnQty: Long = 0,
    val rejectQty: Long = 0,
    val rejectReturnQty: Long = 0,
    val returnAmount: BigDecimal = BigDecimal.ZERO,
    val rejectAmount: BigDecimal = BigDecimal.ZERO,
    val rejectReturnAmount: BigDecimal = BigDecimal.ZERO,
    /** 退货率，导出值为百分数（如 8.5 表示 8.5%） */
    val returnRate: BigDecimal? = null,
    val rejectRate: BigDecimal? = null,
    val rejectReturnRate: BigDecimal? = null,
    val productLink: String? = null,
    val batchNo: String? = null,
    val importedAt: LocalDateTime? = null,
    val importedBy: Long? = null,
    val createdAt: LocalDateTime? = null,
    val updatedAt: LocalDateTime? = null
)
