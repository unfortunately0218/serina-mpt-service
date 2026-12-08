package com.soofashion.mpts.module.inventory.dto

import java.io.Serializable
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 断货预估分页结果。
 *
 * 销量窗口以聚水潭最新订单时间为截止日；分仓按唯品会货号前缀配置归类，
 * 仅保留主仓/主仓（线下款）款式；库存仍按主仓 + 进货仓 + 云仓全国合计。
 */
data class StockoutForecastPage(
    val current: Long = 1,
    val size: Long = 20,
    val total: Long = 0,
    val records: List<StockoutMsnRow> = emptyList(),
    val summary: StockoutForecastSummary = StockoutForecastSummary(),
    val categories: List<String> = emptyList(),
    val statStart: LocalDate? = null,
    val statEnd: LocalDate? = null,
    val boxImportedAt: LocalDateTime? = null,
    val cloudImportedAt: LocalDateTime? = null,
    val warehouse: String = "ALL",
    val warehouseName: String = "全部（主仓+主仓（线下款））"
) : Serializable

/** 断货预估明细导出文件（xlsx 二进制 + 文件名） */
data class StockoutForecastExportFile(
    val fileName: String,
    val content: ByteArray
)

/** 货号级预估汇总（随关键字/分类筛选变化） */
data class StockoutForecastSummary(
    val totalCount: Int = 0,
    val outOfStockCount: Int = 0,
    val lowStockCount: Int = 0,
    val normalCount: Int = 0,
    val totalStock: Long = 0,
    val salesQty: Long = 0,
    val excludedNoSalesCount: Int = 0,
    /** 已忽略款式数量（不计入上方预警汇总） */
    val ignoredCount: Int = 0
) : Serializable

/** 货号级断货预估行 */
data class StockoutMsnRow(
    val msn: String = "",
    val osn: String = "",
    val productName: String = "",
    val imageUrl: String? = null,
    val categoryName: String = "",
    /** 唯品会前缀分仓：主仓 / 主仓（线下款） */
    val warehouse: String = "",
    val warehouseName: String = "",
    /** 款维度货期（天） */
    val leadTimeDays: Int = 10,
    val mainStock: Int = 0,
    val purchaseStock: Int = 0,
    val tmallStock: Int = 0,
    val boxStock: Int = 0,
    val cloudStock: Int = 0,
    val totalStock: Int = 0,
    val barcodeCount: Int = 0,
    val outOfStockBarcodeCount: Int = 0,
    val salesQty: Long = 0,
    /** 销量窗口内的平台站点明细，合计等于 salesQty */
    val platformSales: List<StockoutPlatformSales> = emptyList(),
    val dailySales: BigDecimal = BigDecimal.ZERO,
    val sellableDays: BigDecimal = BigDecimal.ZERO,
    /** OUT_OF_STOCK 已断货 / LOW_STOCK 即将断货 / NORMAL 正常 */
    val status: String = "NORMAL",
    /** 款号已加入忽略名单：不参与断货预警汇总，默认不展示 */
    val ignored: Boolean = false,
    /** 货号备注（人工维护，可按备注筛选） */
    val remark: String = "",
    /** 款维度是否可补货 */
    val replenishable: Boolean = true,
    /** 款维度补货起订量 */
    val replenishMoq: Int = 0,
    /** 商品库中的款记录 ID；为空表示该款不在商品库，不能在此页修改补货属性 */
    val productId: Long? = null
) : Serializable

/** 货号下条码明细 */
data class StockoutBarcodeView(    val msn: String = "",
    val osn: String = "",
    val totalStock: Int = 0,
    val dailySales: BigDecimal = BigDecimal.ZERO,
    val sellableDays: BigDecimal = BigDecimal.ZERO,
    val msnStatus: String = "NORMAL",
    val barcodes: List<StockoutBarcodeRow> = emptyList()
) : Serializable

/** 条码库存明细；条码无独立销量，状态跟随所属货号预警 */
data class StockoutBarcodeRow(
    val barcode: String = "",
    val mainStock: Int = 0,
    val purchaseStock: Int = 0,
    val tmallStock: Int = 0,
    val boxStock: Int = 0,
    val cloudStock: Int = 0,
    val totalStock: Int = 0,
    /** OUT_OF_STOCK 已断货 / LOW_STOCK 即将断货 / NORMAL 有货 */
    val status: String = "NORMAL"
) : Serializable

/** 销量窗口内的平台站点（+ 店铺）销量：聚水潭订单按 platform_site、shop_name 汇总 */
data class StockoutPlatformSales(
    val platform: String = "",
    /** 店铺名称；唯品会、爱库存不区分店铺，为空 */
    val shopName: String = "",
    val quantity: Long = 0
) : Serializable

/** 销量窗口内按货号汇总（附带货号主数据，避免全表目录聚合） */
data class MsnSalesRow(
    var msn: String = "",
    var osn: String = "",
    var productName: String = "",
    var imageUrl: String? = null,
    var categoryName: String = "未分类",
    var salesQty: Long = 0
)

/** 聚水潭订单按条码汇总（platform / shopName 为平台站点与店铺，用于销量明细下钻） */
data class JstBarcodeSalesRow(
    var barcode: String = "",
    var osn: String = "",
    var productName: String = "",
    var platform: String = "",
    var shopName: String = "",
    var salesQty: Long = 0
)

/** 商品/SKU 条码映射 */
data class ProductBarcodeRow(
    var barcode: String = "",
    var msn: String = "",
    var osn: String = "",
    var productName: String = ""
)

/** 库存快照按条码汇总 */
data class BarcodeStockRow(
    var barcode: String = "",
    var stock: Int = 0
)

/** 箱及仓位库存按条码汇总（一次查询同时取主仓 / 进货仓 / 天猫仓，避免多次全表聚合） */
data class BoxStockRow(
    var barcode: String = "",
    var mainStock: Int = 0,
    var purchaseStock: Int = 0,
    var tmallStock: Int = 0
)

/** 云仓分仓库存 */
data class BranchStockRow(
    var branchName: String = "",
    var stock: Long = 0
)

/** 货号-供应商归属（首页看板按供应商汇总） */
data class MsnSupplierRow(
    var msn: String = "",
    var supplier: String = ""
)

/** 供应商维度库存 */
data class SupplierStockRow(
    val supplierName: String = "",
    val stock: Long = 0,
    val msnCount: Int = 0
)

/** 货号-款号归属（库存按款号汇总） */
data class MsnOsnRow(
    var msn: String = "",
    var osn: String = ""
)

/** 商品款维度货期 */
data class ProductLeadTimeRow(
    var osn: String = "",
    var leadTimeDays: Int = 10
)

/** 分仓筛选项 */
data class WarehouseOption(
    val code: String = "ALL",
    val name: String = "全部（主仓+主仓（线下款））",
    val type: String = "VIP"
) : Serializable

/** 批量忽略/取消忽略款式 */
data class StockoutIgnoreRequest(
    val osns: List<String> = emptyList(),
    val ignored: Boolean = true
)

/** 保存货号备注：remark 为空表示清空 */
data class StockoutRemarkRequest(
    val msn: String = "",
    val remark: String = ""
)

/** 修改款维度补货属性（货期 / 是否可补），仅更新传入字段 */
data class StockoutReplenishRequest(
    val osn: String = "",
    val leadTimeDays: Int? = null,
    val replenishable: Boolean? = null
)

/** 首页库存看板 */
data class StockoutDashboard(
    val totalStock: Long = 0,
    val mainStock: Long = 0,
    val purchaseStock: Long = 0,
    val tmallStock: Long = 0,
    val cloudStock: Long = 0,
    val totalMsnCount: Int = 0,
    val outOfStockCount: Int = 0,
    val lowStockCount: Int = 0,
    val normalCount: Int = 0,
    val excludedNoSalesCount: Int = 0,
    val statStart: LocalDate? = null,
    val statEnd: LocalDate? = null,
    val boxImportedAt: LocalDateTime? = null,
    val cloudImportedAt: LocalDateTime? = null,
    val composition: List<BranchStockRow> = emptyList(),
    /** 唯品会前缀分仓（主仓 / 主仓（线下款））库存分布 */
    val vipBranches: List<BranchStockRow> = emptyList(),
    /** 供应商维度库存（按商品资料供应商汇总，未维护的归入「未设置供应商」） */
    val supplierStocks: List<SupplierStockRow> = emptyList(),
    val cloudBranches: List<BranchStockRow> = emptyList(),
    val topRisk: List<StockoutMsnRow> = emptyList()
) : Serializable
