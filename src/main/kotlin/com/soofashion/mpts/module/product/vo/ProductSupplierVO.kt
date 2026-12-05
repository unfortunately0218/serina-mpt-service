package com.soofashion.mpts.module.product.vo

import java.io.Serializable

/**
 * 商品供应商筛选项
 *
 * @param name    供应商名称
 * @param codes   该供应商在商品资料中出现的供应商编码
 * @param initial 拼音首字母（A-Z），无法识别时为 #
 */
data class ProductSupplierVO(
    val name: String = "",
    val codes: List<String> = emptyList(),
    val initial: String = "#"
) : Serializable
