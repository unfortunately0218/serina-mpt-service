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
    /** 商品资料供应商 */
    val supplier: String = "",
    /** 商品资料供应商编码 */
    val supplierCode: String = "",
    /** 与商品列表一致的标签：清仓 / 独占 / 保留 / 销售分层 / 商品标签 */
    val tags: List<String> = emptyList(),
    /** 商品自定义标签（不含清仓/独占/保留/分层），用于标签筛选 */
    val productTags: List<String> = emptyList(),
    /** 销售分层等级：1-6，0 表示未计算 */
    val salesTier: Int = 0,
    val salesTierName: String = "",
    /** 销售分层附加标签（过季下架款 / 非应季爆款 / 应季款） */
    val salesTierTags: List<String> = emptyList(),
    /** 所属已推进清仓计划名称 */
    val clearancePlanName: String? = null,
    /** 平台独占 */
    val exclusivePlatform: String? = null,
    /** 平台保留 */
    val reservedPlatforms: List<String> = emptyList(),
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
    /** 补货在途（按所选回货时间汇总，条码级合计） */
    val inTransitQty: Int = 0,
    val barcodeCount: Int = 0,
    val outOfStockBarcodeCount: Int = 0,
    val salesQty: Long = 0,
    /** 销量窗口内的平台站点明细，合计等于 salesQty */
    val platformSales: List<StockoutPlatformSales> = emptyList(),
    val dailySales: BigDecimal = BigDecimal.ZERO,
    val sellableDays: BigDecimal = BigDecimal.ZERO,
    /** 条码维度预警明细（页面仍按到色展示，文案列出具体条码） */
    val barcodeAlerts: List<StockoutBarcodeAlert> = emptyList(),
    /** 行状态取条码中最严重的一个：OUT_OF_STOCK / LOW_STOCK / NORMAL */
    val status: String = "NORMAL",
    /** 款号已加入忽略名单：不参与断货预警汇总，默认不展示 */
    val ignored: Boolean = false,
    /** 货号备注（人工维护，可按备注筛选） */
    val remark: String = "",
    /** 备注有效期，到期后备注自动失效 */
    val remarkExpireAt: LocalDateTime? = null,
    /** 款维度是否可补货 */
    val replenishable: Boolean = true,
    /** 款维度补货起订量 */
    val replenishMoq: Int = 0,
    /** 建议补货数量（款合计）：按条码可售差值汇总后按起订量抬升，不可补时为 0 */
    val suggestQty: Int = 0,
    /** 建议补货按尺码拆分（仅含建议数 > 0 的尺码），用于列表悬浮查看明细 */
    val suggestDetails: List<StockoutSuggestDetail> = emptyList(),
    /** 商品库中的款记录 ID；为空表示该款不在商品库，不能在此页修改补货属性 */
    val productId: Long? = null
) : Serializable

/** 建议补货尺码明细：列表悬浮展示「哪个尺码补多少」 */
data class StockoutSuggestDetail(
    val barcode: String = "",
    /** 尺码，为空时前端回退展示条码 */
    val size: String = "",
    val suggestQty: Int = 0
) : Serializable

/** 货号下条码明细 */
data class StockoutBarcodeView(
    val msn: String = "",
    val osn: String = "",
    val totalStock: Int = 0,
    /** 补货在途（款合计） */
    val inTransitQty: Int = 0,
    val dailySales: BigDecimal = BigDecimal.ZERO,
    val sellableDays: BigDecimal = BigDecimal.ZERO,
    val msnStatus: String = "NORMAL",
    /** 款维度建议补货合计，等于下方条码建议之和 */
    val suggestQty: Int = 0,
    /** 款维度是否可补：不可补时建议补货全部为 0 */
    val replenishable: Boolean = true,
    /** 款维度起订量，用于说明建议补货已按起订量抬升 */
    val replenishMoq: Int = 0,
    val barcodes: List<StockoutBarcodeRow> = emptyList()
) : Serializable

/** 条码库存明细；断货状态按条码自身库存与销量判断 */
data class StockoutBarcodeRow(
    val barcode: String = "",
    /** 尺码（product_sku.size），用于预警文案「XX码」 */
    val size: String = "",
    val mainStock: Int = 0,
    val purchaseStock: Int = 0,
    val tmallStock: Int = 0,
    val boxStock: Int = 0,
    val cloudStock: Int = 0,
    val totalStock: Int = 0,
    /** 条码补货在途 */
    val inTransitQty: Int = 0,
    val salesQty: Long = 0,
    val dailySales: BigDecimal = BigDecimal.ZERO,
    val sellableDays: BigDecimal = BigDecimal.ZERO,
    /** OUT_OF_STOCK 已断货 / LOW_STOCK 即将断货 / NORMAL 有货 */
    val status: String = "NORMAL",
    /** 条码建议补货数量（按该尺码货期需求与库存差值计算，款起订量抬升部分按销量占比分摊） */
    val suggestQty: Int = 0
) : Serializable

/** 条码维度预警：页面按到色展示时用来生成「XX码已断货 / XX码即将断货」 */
data class StockoutBarcodeAlert(
    val barcode: String = "",
    /** 尺码，为空时前端回退展示条码 */
    val size: String = "",
    val totalStock: Int = 0,
    /** 条码补货在途 */
    val inTransitQty: Int = 0,
    /** 窗口内销量 */
    val salesQty: Long = 0,
    val dailySales: BigDecimal = BigDecimal.ZERO,
    val sellableDays: BigDecimal = BigDecimal.ZERO,
    /** OUT_OF_STOCK 已断货 / LOW_STOCK 即将断货 / NORMAL 正常 */
    val status: String = "NORMAL",
    /** 建议补货数量：覆盖货期销量的库存缺口，款起订量抬升部分按销量占比分摊 */
    val suggestQty: Int = 0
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

/** 商品/SKU 条码映射（size 仅 SKU 映射有值） */
data class ProductBarcodeRow(
    var barcode: String = "",
    var msn: String = "",
    var osn: String = "",
    var productName: String = "",
    var size: String = ""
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

/** 保存货号备注：remark 为空表示清空；expireAt 为 yyyy-MM-dd，缺省按 15 天后过期 */
data class StockoutRemarkRequest(
    val msn: String = "",
    val remark: String = "",
    val expireAt: String? = null
)

/** 修改款维度补货属性（货期 / 是否可补），仅更新传入字段 */
data class StockoutReplenishRequest(
    val osn: String = "",
    val leadTimeDays: Int? = null,
    val replenishable: Boolean? = null
)

/** 补货在途明细（inventory_in_transit 原始行，支持人工维护） */
data class InTransitRow(
    val barcode: String = "",
    val expectedDate: String = "",
    val qty: Int = 0,
    val importedBy: String? = null,
    val importedAt: LocalDateTime? = null
) : Serializable

/** 人工维护补货在途：qty 为 0 表示删除该条码在该回货日期的记录 */
data class InTransitSaveRequest(
    val barcode: String = "",
    val expectedDate: String = "",
    val qty: Int = 0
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
