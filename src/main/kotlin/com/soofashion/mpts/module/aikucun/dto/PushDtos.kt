package com.soofashion.mpts.module.aikucun.dto

import java.math.BigDecimal

/** 发布 overrides（前端可选覆盖） */
data class PushOverrides(
    val brandId: String? = null,
    val categoryCode: String? = null,
    val productTypeCode: String? = null,
    val shopCode: String? = null,
    val sevenDayReturn: Int? = null,
    val exchangeGoods: Boolean? = null,
    val price: PriceOverrides? = null,
    /** 颜色 -> 色号（merchantMainPropertyNo）覆盖 */
    val colorMsn: Map<String, String>? = null,
    /** 材质/成分（必填，1~30 字） */
    val material: String? = null,
    /** 其它基本属性覆盖/补充 */
    val basicProperties: List<BasicPropertyInput>? = null,
    /** 尺码图：本地图片 id 或 storageKey 二选一 */
    val sizeImage: SizeImageInput? = null
)

data class PriceOverrides(
    val supplyRatio: BigDecimal? = null,
    val crossedRatio: BigDecimal? = null,
    val lowRatio: BigDecimal? = null,
    val crossedUseMarket: Boolean? = null
)

/** 基本属性输入 */
data class BasicPropertyInput(
    val code: String,
    val value: String
)

/** 尺码图输入：imageId 为本商品图片集合中的图片 id；key 为手动分片上传得到的 storageKey */
data class SizeImageInput(
    val imageId: Long? = null,
    val key: String? = null
)

/** 单款发布请求 */
data class PublishRequest(
    val productId: Long,
    val overrides: PushOverrides? = null
)

/** 批量发布请求 */
data class BatchPublishRequest(
    val productIds: List<Long> = emptyList(),
    val overrides: PushOverrides? = null
)

// ====================== 结果（preflight/publish/retry 同构） ======================

data class ImageResult(
    val localUrl: String,
    val sceneName: String? = null,
    val fileId: String? = null,
    val ok: Boolean,
    val error: String? = null,
    /** 本地图片 id（前端选择尺码图用） */
    val id: Long? = null,
    /** 图片归属货号（null 表示款级图） */
    val msn: String? = null
)

/** 发布弹窗预览：将上传的图片 + 即时违禁词检查结果 */
data class UploadPlanResult(
    val images: List<ImageResult>,
    val forbiddenCheck: ForbiddenCheckResult
)

data class SkuResult(
    val barcode: String,
    val color: String,
    val size: String,
    val ok: Boolean,
    val error: String? = null
)

data class GroupResult(
    val color: String,
    val merchantMainPropertyNo: String,
    val propertyPicCount: Int,
    val skuCount: Int,
    val warnings: List<String> = emptyList()
)

data class PublishResult(
    val success: Boolean,
    val productId: Long,
    val osn: String,
    val itemCode: String? = null,
    val recordId: Long? = null,
    val status: String,
    val env: String,
    val productName: String? = null,
    val groupCount: Int = 0,
    val imageCount: Int = 0,
    val skuCount: Int = 0,
    val imageResults: List<ImageResult> = emptyList(),
    val skuResults: List<SkuResult> = emptyList(),
    val groupResults: List<GroupResult> = emptyList(),
    val warnings: List<String> = emptyList(),
    val errors: List<String> = emptyList(),
    val message: String? = null,
    /** 违禁词检查结果（正式发布时返回） */
    val forbiddenCheck: ForbiddenCheckResult? = null
)
