package com.soofashion.mpts.module.ecommerce.dto

import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 店铺统一视图：内置店铺由平台数据派生（builtin=true，不可删除），
 * 自定义店铺来自 ecommerce_custom_shop（builtin=false，可编辑删除）。
 */
data class EcommerceShopOption(
    /** 唯一键，格式 平台|代号 */
    val shopKey: String = "",
    /** 平台代码：vip / tmall / pdd / aikucun / douyin 等 */
    val platform: String = "",
    val shopName: String = "",
    /** 店铺代号，内置店铺取自平台数据 */
    val shopCode: String = "",
    val builtin: Boolean = false,
    /** 自定义店铺主键，内置店铺为 null */
    val customId: Long? = null,
    /** 报表排序值，越小越靠前；null 表示未设置，排在已设置排序的店铺之后 */
    val sortOrder: Int? = null
) : Serializable

/** 自定义店铺新增/编辑入参 */
data class EcommerceShopSaveRequest(
    val platform: String = "",
    val shopName: String = "",
    val shopCode: String = "",
    val sortOrder: Int? = null
) : Serializable

/** 内置店铺代号编辑入参 */
data class EcommerceBuiltinShopCodeRequest(
    /** 当前唯一键（可能已是被覆盖过的代号） */
    val shopKey: String = "",
    val shopCode: String = "",
    val sortOrder: Int? = null
) : Serializable

/** 月度目标行：包含所有店铺，未设置目标的字段为 null */
data class EcommerceShopTargetRow(
    val shopKey: String = "",
    val platform: String = "",
    val shopName: String = "",
    val shopCode: String = "",
    val builtin: Boolean = false,
    val targetId: Long? = null,
    val targetAmount: BigDecimal? = null
) : Serializable

data class EcommerceShopTargetItem(
    val shopKey: String = "",
    val targetAmount: BigDecimal? = null
) : Serializable

data class EcommerceShopTargetSaveRequest(
    /** 目标月份，格式 yyyy-MM */
    val month: String = "",
    val items: List<EcommerceShopTargetItem> = emptyList()
) : Serializable

data class EcommerceShopYearTargetItem(
    val shopKey: String = "",
    val targetAmount: BigDecimal? = null
) : Serializable

data class EcommerceShopYearTargetSaveRequest(
    /** 目标年份，如 2026 */
    val year: Int = 0,
    val items: List<EcommerceShopYearTargetItem> = emptyList()
) : Serializable

/** 日报表快捷编辑：单店铺单日销售额 */
data class EcommerceShopDailyQuickSaveRequest(
    val shopKey: String = "",
    val statDate: LocalDate? = null,
    val salesAmount: BigDecimal? = null
) : Serializable

/** 日报表快捷编辑：单店铺单月销售额目标 */
data class EcommerceShopTargetQuickSaveRequest(
    val shopKey: String = "",
    val month: String = "",
    val targetAmount: BigDecimal? = null
) : Serializable

/** 店铺日销导入模板文件 */
data class EcommerceShopDailyTemplateFile(
    val fileName: String,
    val content: ByteArray
)

/** 店铺月度目标导入模板文件 */
data class EcommerceShopTargetTemplateFile(
    val fileName: String,
    val content: ByteArray
)

/** 店铺年度目标导入模板文件 */
data class EcommerceShopYearTargetTemplateFile(
    val fileName: String,
    val content: ByteArray
)
