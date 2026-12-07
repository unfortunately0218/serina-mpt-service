package com.soofashion.mpts.module.product.service

/**
 * 货盘表导出维度
 *
 * key 为前后端约定的稳定标识，title 为表头文案，width 为列宽（字符数），group 用于前端分组展示。
 * 导出列顺序始终按本清单声明顺序拼接，与用户勾选顺序无关，保证同一方案每次导出列序一致。
 */
data class OfferingField(
    val key: String,
    val title: String,
    val width: Int,
    val group: String
)

object OfferingFields {

    const val GROUP_BASIC = "basic"
    const val GROUP_PLATFORM = "platform"
    const val GROUP_PRICE = "price"
    const val GROUP_STOCK = "stock"
    const val GROUP_SALES = "sales"

    val ALL: List<OfferingField> = listOf(
        OfferingField("image", "主图", 11, GROUP_BASIC),
        OfferingField("name", "商品名称", 42, GROUP_BASIC),
        OfferingField("spuId", "唯品会SPU-ID", 20, GROUP_BASIC),
        OfferingField("osn", "款号", 14, GROUP_BASIC),
        OfferingField("msn", "货号", 16, GROUP_BASIC),
        OfferingField("color", "颜色", 12, GROUP_BASIC),
        OfferingField("seasons", "季节", 10, GROUP_BASIC),
        OfferingField("category", "品类", 14, GROUP_BASIC),
        OfferingField("brandSn", "品牌SN", 12, GROUP_BASIC),
        OfferingField("brandName", "品牌名称", 16, GROUP_BASIC),
        OfferingField("supplier", "供应商", 16, GROUP_BASIC),
        OfferingField("supplierCode", "供应商编码", 12, GROUP_BASIC),
        OfferingField("offlineStyle", "线下款", 9, GROUP_BASIC),
        OfferingField("exclusive", "平台独占", 11, GROUP_PLATFORM),
        OfferingField("reserved1", "平台保留1", 11, GROUP_PLATFORM),
        OfferingField("reserved2", "平台保留2", 11, GROUP_PLATFORM),
        OfferingField("salesTier", "销售分层", 10, GROUP_PLATFORM),
        OfferingField("salesTierTags", "附加分层", 16, GROUP_PLATFORM),
        OfferingField("tag1", "商品标签1", 14, GROUP_PLATFORM),
        OfferingField("tag2", "商品标签2", 14, GROUP_PLATFORM),
        OfferingField("tag3", "商品标签3", 14, GROUP_PLATFORM),
        OfferingField("marketMin", "市场价(最低)", 13, GROUP_PRICE),
        OfferingField("marketMax", "市场价(最高)", 13, GROUP_PRICE),
        OfferingField("saleMin", "销售价(最低)", 13, GROUP_PRICE),
        OfferingField("saleMax", "销售价(最高)", 13, GROUP_PRICE),
        OfferingField("costMin", "含税成本(最低)", 13, GROUP_PRICE),
        OfferingField("costMax", "含税成本(最高)", 13, GROUP_PRICE),
        OfferingField("floorMin", "唯品会底价(最低)", 13, GROUP_PRICE),
        OfferingField("floorMax", "唯品会底价(最高)", 13, GROUP_PRICE),
        OfferingField("stockTotal", "库存合计", 11, GROUP_STOCK),
        OfferingField("cloudStock", "云仓库存", 11, GROUP_STOCK),
        OfferingField("boxMainStock", "主仓库存", 11, GROUP_STOCK),
        OfferingField("boxPurchaseStock", "进货仓库存", 12, GROUP_STOCK),
        OfferingField("replenishable", "是否可补", 9, GROUP_STOCK),
        OfferingField("leadTime", "货期(天)", 10, GROUP_STOCK),
        OfferingField("moq", "补货起订量", 12, GROUP_STOCK),
        OfferingField("skuStatus", "商品状态", 10, GROUP_STOCK),
        OfferingField("aikucun", "爱库存已上传", 12, GROUP_STOCK),
        OfferingField("sales7d", "近7天销量", 11, GROUP_SALES),
        OfferingField("sales30d", "近30天销量", 12, GROUP_SALES),
        OfferingField("createTime", "创建时间", 20, GROUP_SALES),
        OfferingField("updateTime", "更新时间", 20, GROUP_SALES)
    )

    private val byKey: Map<String, OfferingField> = ALL.associateBy { it.key }

    /** 全部维度 key，默认方案用 */
    val ALL_KEYS: List<String> = ALL.map { it.key }

    /**
     * 归一化用户传入的维度：
     * - 空值或全部非法时回退为全量维度（保持导出可用，不因脏方案报错）
     * - 忽略未知 key、去重，并按 [ALL] 的声明顺序输出
     */
    fun normalize(keys: List<String>?): List<OfferingField> {
        val wanted = keys.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        if (wanted.isEmpty()) return ALL
        val picked = ALL.filter { it.key in wanted }
        return picked.ifEmpty { ALL }
    }

    fun isValid(key: String): Boolean = byKey.containsKey(key)
}
