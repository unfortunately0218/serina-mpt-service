package com.soofashion.mpts.module.product.vo

import java.io.Serializable
import java.math.BigDecimal

/**
 * 唯品会价格体系行（货号维度）
 *
 * - 五档价格为空表示不参加该等级活动；
 * - 每一档的对标价来自平台导入的该等级对标价（日常活动没有对标价）。
 */
data class VipPricePlanVO(
    val msn: String = "",
    val osn: String = "",
    /** MID = 唯品会商品ID（挂在货号下展示） */
    val mid: String? = null,
    /** SPUID = 款对应的 SPU 标识（挂在款号下展示） */
    val spuId: String? = null,
    /** 唯品会商品链接（罗盘同步的商品链接，用于「打开商品」） */
    val productUrl: String? = null,
    val color: String = "",
    val productName: String = "",
    /** 三级品类 */
    val category: String = "",
    /** 列表图（原图） */
    val imageUrl: String? = null,
    /** 列表缩略图 */
    val imageThumb: String? = null,
    /** 唯品价（取商品销售价） */
    val salePrice: BigDecimal? = null,

    val dailyPrice: BigDecimal? = null,
    val goldPrice: BigDecimal? = null,
    val platinumPrice: BigDecimal? = null,
    val superPlatinumPrice: BigDecimal? = null,
    val specialPrice: BigDecimal? = null,

    /** 含税成本 / 唯品会底价 */
    val costPrice: BigDecimal? = null,
    val floorPrice: BigDecimal? = null,

    /** 近 7 天销售量（罗盘，货号粒度） */
    val salesQty7d: Long = 0,

    /** 近 7 天销售额（罗盘，货号粒度） */
    val salesAmount7d: BigDecimal? = null,

    /** 同款（款号）下近 7 天销售额最高的那个货号的销售额 */
    val styleMaxSales7d: BigDecimal? = null,

    /** 同款（款号）下近 7 天销售额合计 */
    val styleSalesAmount7d: BigDecimal? = null,

    /** 平台对标价详情（对标活动与历史最低价，导入表有记录时返回） */
    val benchmarkInfo: VipPriceBenchmarkInfo? = null,

    /** 各价格段明细（价格、该档平台对标价、成本/底价倍率），每档一行 */
    val levelRatios: List<VipPriceLevelRatio> = emptyList(),

    /** 成本倍率低于下限的等级 */
    val costRatioLevels: List<Int> = emptyList(),

    /** 底价倍率低于下限的等级 */
    val floorRatioLevels: List<Int> = emptyList(),

    /** 同款是否还有其它货号（用于同款不同价判断） */
    val styleMsnCount: Int = 0,

    /** 警示编码：OVER_BENCHMARK / GAP / COST_RATIO / FLOOR_RATIO / STYLE_DIFF / NO_BASE */
    val warnings: List<String> = emptyList(),

    /** 落库的警示明细（列表只读，可单条删除） */
    val warningItems: List<VipPriceWarningVO> = emptyList(),

    /** 备注（可编辑、可模糊筛选） */
    val remark: String = "",

    /** 价格高于该档对标价的等级 */
    val overLevels: List<Int> = emptyList(),

    /** 档差不达标的等级（该等级相对上一等级档差不足） */
    val gapLevels: List<Int> = emptyList(),

    /** 同款不同价涉及的等级 */
    val styleDiffLevels: List<Int> = emptyList()
) : Serializable

/** 一条落库的警示（带主键，列表里可删除） */
data class VipPriceWarningVO(
    val id: Long = 0,
    val code: String = "",
    val detail: String = "",
    /** 涉及等级 id */
    val levels: List<Int> = emptyList()
) : Serializable

/** 平台对标价详情：对标的是哪一场单品活动、历史最低价时间与参加活动价 */
data class VipPriceBenchmarkInfo(
    val activityId: String = "",
    val activityName: String = "",
    val activityStartTime: String? = null,
    val activityEndTime: String? = null,
    /** 单品活动规划类型 */
    val activityType: String = "",
    /** 历史最低价时间 */
    val histLowTime: String? = null,
    /** 对标活动的参加活动价（导入表「历史唯品价」） */
    val activityPrice: BigDecimal? = null,
    val sourceFile: String = ""
) : Serializable

/** 单个价格段的明细 */data class VipPriceLevelRatio(
    val level: Int = 0,
    /** 该档价格，空表示不参加 */
    val price: BigDecimal? = null,
    /** 该档平台对标价（日常活动没有对标价，为 null） */
    val benchmark: BigDecimal? = null,
    /** 平台文件里的对标价系数（上一次活动使用，仅记录） */
    val coefficient: BigDecimal? = null,
    /** 价格 / 含税成本 */
    val costRatio: BigDecimal? = null,
    /** 价格 / 唯品会底价 */
    val floorRatio: BigDecimal? = null
) : Serializable
