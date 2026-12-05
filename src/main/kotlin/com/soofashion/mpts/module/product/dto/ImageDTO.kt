package com.soofashion.mpts.module.product.dto

import com.soofashion.mpts.module.product.entity.ProductImageEntity.ImageType

/**
 * 添加图片请求
 */
data class ImageAddDTO(
    /** 款号 */
    var osn: String = "",
    /** 货号 */
    var msn: String? = null,
    /** 图片类型 */
    var imageType: ImageType = ImageType.MAIN,
    /** 图片链接 */
    var url: String = "",
    /** 排序 */
    var position: Int = 0
)

/**
 * 更新图片请求（传 null 表示不修改）
 *
 * 归属(msn)变更需要显式标志 [msnChanged]：msn 为 null 时无法区分「不修改」与「置空(款级)」。
 * msnChanged=true 时，msn 取 trim 后的值，空串归一化为 null（款级公共图）。
 */
data class ImageUpdateDTO(
    var imageType: ImageType? = null,
    var url: String? = null,
    var position: Int? = null,
    var msn: String? = null,
    var msnChanged: Boolean = false
)
