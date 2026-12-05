package com.soofashion.mpts.module.inventory.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 数据库实体：warehouse_box_stock（箱及仓位库存快照）
 *
 * 数据来源为仓库系统导出的「箱及仓位库存」Excel，整表覆盖导入。
 * 业务唯一键：(system_box_no, product_code)。
 */
@TableName("warehouse_box_stock")
data class WarehouseBoxStockEntity(

    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 库存类型（仓位/箱/暂存位） */
    var stockType: String = "",

    /** 箱号 */
    var boxNo: String? = null,

    /** 商品编码 */
    var productCode: String = "",

    /** 国标码 */
    var nationalCode: String? = null,

    /** 款式编码 */
    var styleCode: String? = null,

    /** 供应商商品款号 */
    var supplierStyleNo: String? = null,

    /** 供应商商品编码 */
    var supplierProductCode: String? = null,

    /** 名称 */
    var productName: String = "",

    /** 商品标签 */
    var productTag: String? = null,

    /** 颜色及规格 */
    var colorSpec: String? = null,

    /** 数量 */
    var quantity: Int = 0,

    /** 总体积(cm³) */
    var totalVolume: BigDecimal? = null,

    /** 批次预占数 */
    var reservedQty: Int = 0,

    /** 标准装箱数 */
    var standardBoxQty: Int? = null,

    /** 仓位 */
    var location: String? = null,

    /** 仓位分组 */
    var locationGroup: String? = null,

    /** 所在仓库 */
    var warehouseName: String = "",

    /** 创建日期（来源系统） */
    var sourceCreatedAt: LocalDateTime? = null,

    /** 创建人（来源系统） */
    var sourceCreator: String? = null,

    /** 修改日期（来源系统） */
    var sourceModifiedAt: LocalDateTime? = null,

    /** 绑定出库单号 */
    var boundOutboundNo: String? = null,

    /** 单价 */
    var unitPrice: BigDecimal? = null,

    /** 金额 */
    var amount: BigDecimal? = null,

    /** 普通商品资料供应商 */
    var supplierName: String? = null,

    /** 系统箱号 */
    var systemBoxNo: String = "",

    /** 导入批次号 */
    var batchNo: String = "",

    /** 导入时间 */
    var importedAt: LocalDateTime = LocalDateTime.now(),

    /** 导入人 */
    var importedBy: String = ""
) : Serializable
