package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.soofashion.mpts.module.inventory.dto.BarcodeStockRow
import com.soofashion.mpts.module.product.dao.ProductShopShelfMapper
import com.soofashion.mpts.module.product.dao.ProductSkuMapper
import com.soofashion.mpts.module.product.dto.SkuAddDTO
import com.soofashion.mpts.module.product.dto.SkuBatchAddDTO
import com.soofashion.mpts.module.product.dto.SkuUpdateDTO
import com.soofashion.mpts.module.product.entity.ProductShopShelfEntity
import com.soofashion.mpts.module.product.entity.ProductSkuEntity
import com.soofashion.mpts.module.product.vo.MsnStatusVO
import com.soofashion.mpts.module.product.vo.ProductSkuPriceVO
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

/**
 * SKU 服务（product_sku）
 *
 * 规格 = 颜色（color）+ 尺码（size）：同款（osn）下"颜色+尺码"组合唯一，条码全局唯一。
 */
@Service
class ProductSkuService(
    private val productSkuMapper: ProductSkuMapper,
    private val productShopShelfMapper: ProductShopShelfMapper
) {

    /**
     * 新增单个 SKU
     */
    @Transactional
    fun addSku(request: SkuAddDTO): Long {
        if (request.osn.isBlank()) throw IllegalArgumentException("款号(osn)不能为空")
        if (request.barcode.isBlank()) throw IllegalArgumentException("条码(barcode)不能为空")
        checkBarcodeUnique(request.barcode, excludeSkuId = null)

        val sku = ProductSkuEntity(
            osn = request.osn.trim(),
            msn = request.msn?.trim(),
            productCode = request.productCode?.trim()?.ifBlank { null },
            skuId = request.skuId?.trim()?.ifBlank { null },
            barcode = request.barcode.trim(),
            color = request.color.trim(),
            size = request.size.trim(),
            marketPrice = request.marketPrice,
            salePrice = request.salePrice,
            costPrice = request.costPrice,
            floorPrice = request.floorPrice,
            stock = request.stock,
            replenishable = request.replenishable,
            status = 1,
            createTime = LocalDateTime.now(),
            creator = "system"
        )
        productSkuMapper.insert(sku)
        return sku.id ?: throw IllegalStateException("SKU ID 生成失败")
    }

    /**
     * 批量新增 SKU（一次为一个商品创建多个颜色尺码组合，事务）
     */
    @Transactional
    fun batchAddSkus(request: SkuBatchAddDTO): Int {
        if (request.osn.isBlank()) throw IllegalArgumentException("款号(osn)不能为空")
        if (request.skus.isEmpty()) throw IllegalArgumentException("SKU 列表不能为空")

        var created = 0
        request.skus.forEach { item ->
            val dto = SkuAddDTO(
                osn = request.osn,
                msn = request.msn,
                productCode = item.productCode,
                skuId = item.skuId,
                barcode = item.barcode,
                color = item.color,
                size = item.size,
                marketPrice = item.marketPrice,
                salePrice = item.salePrice,
                costPrice = item.costPrice,
                floorPrice = item.floorPrice,
                stock = item.stock,
                replenishable = item.replenishable
            )
            addSku(dto)
            created++
        }
        return created
    }

    /**
     * 按 ID 查询 SKU
     */
    fun getById(id: Long): ProductSkuEntity? {
        return productSkuMapper.selectById(id)
    }

    /**
     * 按条码查询 SKU
     */
    fun getByBarcode(barcode: String): ProductSkuEntity? {
        if (barcode.isBlank()) return null
        return productSkuMapper.selectOne(
            QueryWrapper<ProductSkuEntity>().eq("barcode", barcode.trim())
        )
    }

    /**
     * 查询某商品（款/货）下全部 SKU（按颜色、尺码排序）
     */
    fun listByProduct(osn: String, msn: String? = null): List<ProductSkuEntity> {
        return productSkuMapper.selectList(
            QueryWrapper<ProductSkuEntity>()
                .eq("osn", osn)
                .eq(!msn.isNullOrBlank(), "msn", msn?.trim())
                .orderByAsc("color")
                .orderByAsc("size")
                .orderByAsc("id")
        )
    }

    /**
     * 批量查询各款（osn）的 SKU 上架状态：款级汇总 + 各货号汇总
     *
     * 状态：0-全部下架，1-全部上架，2-部分上架
     */
    fun listStatusSnapshotsByOsns(osns: Collection<String>): Map<String, ProductSkuStatusSnapshot> {
        val codes = osns.filter { it.isNotBlank() }.distinct()
        if (codes.isEmpty()) return emptyMap()
        return productSkuMapper.selectList(
            QueryWrapper<ProductSkuEntity>()
                .select("osn", "msn", "status", "product_code", "replenishable")
                .`in`("osn", codes)
        ).groupBy { it.osn }.mapValues { (_, skus) ->
            val msnStatuses = skus.filter { !it.msn.isNullOrBlank() }
                .groupBy { it.msn?.trim().orEmpty() }
                .map { (msn, list) ->
                    MsnStatusVO(
                        msn = msn,
                        status = aggregateStatus(list.map { it.status }),
                        productCode = list.firstNotNullOfOrNull { it.productCode?.trim()?.ifBlank { null } }
                    )
                }
                .sortedBy { it.msn }
            ProductSkuStatusSnapshot(
                overallStatus = aggregateStatus(skus.map { it.status }),
                msnStatuses = msnStatuses,
                shelfProductCode = pickShelfProductCode(msnStatuses),
                skuCount = skus.size,
                allReplenishable = skus.all { it.replenishable }
            )
        }
    }

    /**
     * 批量查询各款（osn）的 SKU 价格明细：市场价、销售价、含税成本、唯品会底价。
     *
     * 列表页一次取全页 SKU，避免逐款查询。
     */
    fun listPriceSnapshotsByOsns(osns: Collection<String>): Map<String, List<ProductSkuPriceVO>> {
        val codes = osns.filter { it.isNotBlank() }.distinct()
        if (codes.isEmpty()) return emptyMap()
        val skus = productSkuMapper.selectList(
            QueryWrapper<ProductSkuEntity>()
                .select(
                    "id", "osn", "msn", "color", "size", "barcode",
                    "market_price", "sale_price", "cost_price", "floor_price"
                )
                .`in`("osn", codes)
                .orderByAsc("color")
                .orderByAsc("size")
                .orderByAsc("id")
        )
        val stockMap = stockBreakdownByBarcode(skus.map { it.barcode })
        return skus.groupBy { it.osn }.mapValues { (_, list) ->
            list.map { sku ->
                val stock = stockMap[sku.barcode] ?: StockBreakdown()
                ProductSkuPriceVO(
                    id = sku.id,
                    msn = sku.msn,
                    color = sku.color,
                    size = sku.size,
                    barcode = sku.barcode,
                    marketPrice = sku.marketPrice,
                    salePrice = sku.salePrice,
                    costPrice = sku.costPrice,
                    floorPrice = sku.floorPrice,
                    stock = stock.total,
                    cloudStock = stock.cloud,
                    boxMainStock = stock.main,
                    boxPurchaseStock = stock.purchase,
                    boxTmallStock = stock.tmall
                )
            }
        }
    }

    /**
     * 详情/编辑用：把展示库存替换为「云仓 + 箱及仓位（主仓、进货仓）」的实时汇总值。
     * 只改返回对象，不回写数据库，库存仍以仓库系统导入为准。
     */
    fun applyAvailableStock(skus: List<ProductSkuEntity>): List<ProductSkuEntity> {
        if (skus.isEmpty()) return skus
        val stockMap = stockBreakdownByBarcode(skus.map { it.barcode })
        skus.forEach { sku -> sku.stock = stockMap[sku.barcode]?.total ?: 0 }
        return skus
    }

    /** 按条码汇总商品可用库存：箱及仓位（主仓 + 进货仓 + 天猫仓）+ 云仓 */
    internal fun stockBreakdownByBarcode(barcodes: Collection<String>): Map<String, StockBreakdown> {
        val codes = barcodes.filter { it.isNotBlank() }.distinct()
        if (codes.isEmpty()) return emptyMap()
        val boxStock = productSkuMapper.selectBoxStockBreakdownByBarcodes(codes)
            .associateBy { it.barcode }
        val cloudStock = productSkuMapper.selectCloudStockByBarcodes(codes)
            .associate { it.barcode to it.stock }
        return codes.associateWith { barcode ->
            val box = boxStock[barcode]
            StockBreakdown(
                main = box?.mainStock ?: 0,
                purchase = box?.purchaseStock ?: 0,
                tmall = box?.tmallStock ?: 0,
                cloud = cloudStock[barcode] ?: 0
            )
        }
    }

    /**
     * 款内各颜色的可售库存（按 SKU 条码汇总），只返回库存 > 0 的颜色。
     * 供清仓计划展示「有库存的颜色」与款库存合计。
     */
    fun colorStocksByOsns(osns: Collection<String>): Map<String, List<ColorStock>> {
        val codes = osns.filter { it.isNotBlank() }.distinct()
        if (codes.isEmpty()) return emptyMap()
        val skus = codes.chunked(500).flatMap { batch ->
            productSkuMapper.selectList(
                QueryWrapper<ProductSkuEntity>()
                    .select("osn", "color", "barcode")
                    .`in`("osn", batch)
            )
        }
        val stockMap = stockBreakdownByBarcode(skus.map { it.barcode })
        return skus.groupBy { it.osn }.mapValues { (_, list) ->
            list.groupBy { it.color?.trim().orEmpty() }
                .map { (color, items) ->
                    ColorStock(
                        color = color.ifEmpty { "默认" },
                        stock = items.sumOf { stockMap[it.barcode]?.total ?: 0 }
                    )
                }
                .filter { it.stock > 0 }
                .sortedBy { it.color }
        }
    }

    /** 上架货号的 MID：优先全部上架，其次部分上架，最后任意有 MID 的货号 */
    private fun pickShelfProductCode(msnStatuses: List<MsnStatusVO>): String? {
        val withCode = msnStatuses.filter { !it.productCode.isNullOrBlank() }
        return (withCode.firstOrNull { it.status == 1 }
            ?: withCode.firstOrNull { it.status == 2 }
            ?: withCode.firstOrNull())?.productCode
    }

    private fun aggregateStatus(statuses: List<Int>): Int {
        val onCount = statuses.count { it == 1 }
        return when {
            onCount == 0 -> 0
            onCount == statuses.size -> 1
            else -> 2
        }
    }

    /**
     * 按"颜色 + 尺码"查找 SKU（同款 osn 下唯一）
     */
    fun findByColorSize(osn: String, color: String = "", size: String = ""): ProductSkuEntity? {
        if (osn.isBlank()) return null
        return productSkuMapper.selectOne(
            QueryWrapper<ProductSkuEntity>()
                .eq("osn", osn)
                .eq("color", color.trim())
                .eq("size", size.trim())
        )
    }

    /**
     * 更新 SKU 信息（传 null 表示不修改）
     */
    fun updateSku(id: Long, request: SkuUpdateDTO): Boolean {
        val exist = getById(id) ?: throw IllegalArgumentException("SKU不存在：$id")

        val newBarcode = request.barcode ?: exist.barcode
        if (request.barcode?.isBlank() == true) {
            throw IllegalArgumentException("条码(barcode)不能为空")
        }
        if (request.barcode != null) {
            checkBarcodeUnique(newBarcode, excludeSkuId = id)
        }

        // 商品编码按颜色维护：改任意一个尺码，同款同色的全部 SKU 一起更新
        val rawProductCode = request.productCode
        if (rawProductCode != null) {
            val code = rawProductCode.trim().ifBlank { null }
            productSkuMapper.update(
                null,
                UpdateWrapper<ProductSkuEntity>()
                    .eq("osn", exist.osn)
                    .eq("color", exist.color)
                    .set("product_code", code)
            )
        }

        // 货号同样按颜色维护：同色任一尺码改货号，其余尺码同步
        val rawMsn = request.msn
        if (rawMsn != null) {
            val msn = rawMsn.trim().ifBlank { null }
            productSkuMapper.update(
                null,
                UpdateWrapper<ProductSkuEntity>()
                    .eq("osn", exist.osn)
                    .eq("color", exist.color)
                    .set("msn", msn)
            )
        }

        // 尺码 SKU-ID 按单行维护，允许清空
        val rawSkuId = request.skuId
        if (rawSkuId != null) {
            productSkuMapper.update(
                null,
                UpdateWrapper<ProductSkuEntity>()
                    .eq("id", id)
                    .set("sku_id", rawSkuId.trim().ifBlank { null })
            )
        }

        // 是否可补货按颜色维护：同色任一尺码改可补，其余尺码同步
        val rawReplenishable = request.replenishable
        if (rawReplenishable != null) {
            productSkuMapper.update(
                null,
                UpdateWrapper<ProductSkuEntity>()
                    .eq("osn", exist.osn)
                    .eq("color", exist.color)
                    .set("replenishable", rawReplenishable)
            )
        }

        val patch = ProductSkuEntity(
            id = id,
            osn = exist.osn,
            msn = if (rawMsn != null) rawMsn.trim().ifBlank { null } else exist.msn,
            skuId = if (rawSkuId != null) rawSkuId.trim().ifBlank { null } else exist.skuId,
            barcode = newBarcode.trim(),
            color = request.color ?: exist.color,
            size = request.size ?: exist.size,
            marketPrice = request.marketPrice ?: exist.marketPrice,
            salePrice = request.salePrice ?: exist.salePrice,
            costPrice = request.costPrice ?: exist.costPrice,
            floorPrice = request.floorPrice ?: exist.floorPrice,
            stock = request.stock ?: exist.stock,
            replenishable = rawReplenishable ?: exist.replenishable,
            status = request.status ?: exist.status
        )
        return productSkuMapper.updateById(patch) > 0
    }

    /**
     * 更新库存
     */
    fun updateStock(id: Long, stock: Int): Boolean {
        getById(id) ?: throw IllegalArgumentException("SKU不存在：$id")
        return productSkuMapper.update(
            UpdateWrapper<ProductSkuEntity>()
                .eq("id", id)
                .set("stock", stock)
        ) > 0
    }

    /**
     * 删除 SKU
     */
    @Transactional
    fun deleteSku(id: Long): Boolean {
        getById(id) ?: throw IllegalArgumentException("SKU不存在：$id")
        productShopShelfMapper.delete(
            QueryWrapper<ProductShopShelfEntity>().eq("sku_id", id)
        )
        return productSkuMapper.deleteById(id) > 0
    }

    /**
     * 校验条码全局唯一
     */
    private fun checkBarcodeUnique(barcode: String, excludeSkuId: Long?) {
        val count = productSkuMapper.selectCount(
            QueryWrapper<ProductSkuEntity>()
                .eq("barcode", barcode.trim())
                .ne(excludeSkuId != null, "id", excludeSkuId)
        )
        if (count > 0) throw IllegalArgumentException("条码已存在：$barcode")
    }
}

/** 单条码库存拆分：箱主仓 / 箱进货仓 / 箱天猫仓 / 云仓 */
data class StockBreakdown(
    val main: Int = 0,
    val purchase: Int = 0,
    val tmall: Int = 0,
    val cloud: Int = 0
) {
    val total: Int
        get() = main + purchase + tmall + cloud
}

/**
 * 款内颜色库存
 */
data class ColorStock(
    val color: String = "",
    val stock: Int = 0
)

/**
 * 款级 SKU 状态快照
 */
data class ProductSkuStatusSnapshot(
    /** 整个款的 SKU 聚合状态：0-全部下架，1-全部上架，2-部分上架 */
    val overallStatus: Int,
    /** 各货号的 SKU 聚合状态 */
    val msnStatuses: List<MsnStatusVO>,
    /** 上架货号的商品ID（MID） */
    val shelfProductCode: String? = null,
    /** 款内 SKU 总数（用于商城上架状态聚合） */
    val skuCount: Int = 0,
    /** 全部 SKU 是否可补（与编辑页款级口径一致：所有颜色可补才算可补） */
    val allReplenishable: Boolean = true
)
