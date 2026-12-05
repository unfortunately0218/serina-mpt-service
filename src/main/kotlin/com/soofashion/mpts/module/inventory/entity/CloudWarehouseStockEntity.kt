package com.soofashion.mpts.module.inventory.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * 数据库实体：cloud_warehouse_stock（云仓库存快照）
 *
 * 数据来源为唯品会「常态剩余可售库存支持客退导出」，按条码唯一，整表覆盖导入。
 */
@TableName("cloud_warehouse_stock")
data class CloudWarehouseStockEntity(

    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 条码 */
    var barcode: String = "",

    /** 商品名称 */
    var productName: String = "",

    /** 品牌名称 */
    var brandName: String? = null,

    /** 分仓/门店 */
    var branchName: String = "",

    /** 剩余可售库存（-1 为来源系统特殊值，按原值保留） */
    var availableStock: Int = 0,

    /** 华南客退仓可售 */
    var southReturnStock: Int = 0,

    /** 华东客退仓可售 */
    var eastReturnStock: Int = 0,

    /** 导入批次号 */
    var batchNo: String = "",

    /** 导入时间 */
    var importedAt: LocalDateTime = LocalDateTime.now(),

    /** 导入人 */
    var importedBy: String = ""
) : Serializable
