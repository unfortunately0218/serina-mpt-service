package com.soofashion.mpts.module.product.dto

import java.io.Serializable

/**
 * 导入结果
 *
 * 校验不通过时 errors 非空且不落库（success=false）；
 * 校验全部通过才写入，并返回各维度统计。
 */
data class ImportResult(
    /** 是否全部校验通过并已导入 */
    val success: Boolean = false,
    /** 摘要信息 */
    val message: String = "",
    /** 新增商品数 */
    val createdProducts: Int = 0,
    /** 更新商品数 */
    val updatedProducts: Int = 0,
    /** 新增 SKU 数 */
    val createdSkus: Int = 0,
    /** 更新 SKU 数 */
    val updatedSkus: Int = 0,
    /** 导入图片数 */
    val createdImages: Int = 0,
    /** 校验错误明细（校验阶段产生） */
    val errors: List<String> = emptyList()
) : Serializable {

    companion object {
        fun failure(errors: List<String>): ImportResult =
            ImportResult(success = false, message = "校验未通过，共 ${errors.size} 处错误，未导入", errors = errors)

        fun failure(error: String): ImportResult =
            ImportResult(success = false, message = "校验未通过，未导入", errors = listOf(error))
    }
}
