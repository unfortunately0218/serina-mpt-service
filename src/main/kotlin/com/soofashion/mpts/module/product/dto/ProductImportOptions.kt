package com.soofashion.mpts.module.product.dto

/**
 * 商品资料导入时按提交人权限裁剪可写入的字段。
 *
 * 异步任务执行时已无登录上下文，权限在提交时快照进 payload_json。
 */
data class ProductImportOptions(
    /** 编辑成本底价：含税成本、唯品会底价 */
    val canEditPrice: Boolean = true,
    /** 编辑供应商信息：供应商、供应商编码 */
    val canEditSupplier: Boolean = true,
    /** 编辑补货信息：是否可补、货期、补货起订量 */
    val canEditReplenish: Boolean = true
)
