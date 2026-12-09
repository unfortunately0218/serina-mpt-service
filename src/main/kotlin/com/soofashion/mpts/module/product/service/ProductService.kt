package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.aikucun.service.AikucunUploadStatusService
import com.soofashion.mpts.module.compass.dao.WarehousePrefixConfigMapper
import com.soofashion.mpts.module.compass.service.CompassSummaryService
import com.soofashion.mpts.module.inventory.service.StockoutForecastCache
import com.soofashion.mpts.module.product.dao.ProductImageMapper
import com.soofashion.mpts.module.product.dao.ProductMapper
import com.soofashion.mpts.module.product.dao.ProductSkuMapper
import com.soofashion.mpts.module.product.dto.ProductBatchPatchDTO
import com.soofashion.mpts.module.product.dto.ProductCreateDTO
import com.soofashion.mpts.module.product.dto.ProductUpdateDTO
import com.soofashion.mpts.module.product.entity.ProductEntity
import com.soofashion.mpts.module.product.entity.ProductImageEntity
import com.soofashion.mpts.module.product.entity.ProductSkuEntity
import com.soofashion.mpts.module.product.vo.ProductDetailVO
import com.soofashion.mpts.module.product.vo.ProductListVO
import com.soofashion.mpts.module.product.vo.ProductSalesVO
import com.soofashion.mpts.module.product.vo.ProductSupplierVO
import com.soofashion.mpts.module.storage.service.FileStorageService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import tools.jackson.databind.ObjectMapper
import java.text.Collator
import java.time.LocalDateTime
import java.util.Locale

/**
 * 商品服务（product）
 *
 * 聚合商品基础信息、商品图片（product_image）、SKU（product_sku）的查询与维护。
 */
@Service
class ProductService(
    private val productMapper: ProductMapper,
    private val productImageMapper: ProductImageMapper,
    private val productSkuMapper: ProductSkuMapper,
    private val productImageService: ProductImageService,
    private val productSkuService: ProductSkuService,
    private val productShopShelfService: ProductShopShelfService,
    private val productBrandService: ProductBrandService,
    private val productSalesStatsService: ProductSalesStatsService,
    private val productSalesTierService: ProductSalesTierService,
    private val productLockService: ProductLockService,
    private val productClearanceService: ProductClearanceService,
    private val aikucunUploadStatusService: AikucunUploadStatusService,
    private val fileStorageService: FileStorageService,
    private val productMsnPriceService: ProductMsnPriceService,
    private val warehousePrefixConfigMapper: WarehousePrefixConfigMapper,
    private val compassSummaryService: CompassSummaryService,
    private val stockoutForecastCache: StockoutForecastCache,
    private val objectMapper: ObjectMapper
) {

    /**
     * 创建商品
     */
    @Transactional
    fun create(request: ProductCreateDTO): Long {
        if (request.name.isBlank()) throw IllegalArgumentException("商品名称(name)不能为空")
        if (request.osn.isBlank()) throw IllegalArgumentException("款号(osn)不能为空")
        val osn = request.osn.trim()
        // 前端已移除商品编码维护：未传时用 SPUID，仍未传则用款号兜底，保证唯一约束可落库
        val productCode = request.productCode.trim()
            .ifBlank { request.spuId?.trim().orEmpty() }
            .ifBlank { osn }
        val brand = productBrandService.requireBySn(request.brandSn)
        validateLeadTime(request.leadTimeDays)
        validateMoq(request.replenishMoq)
        if (productMapper.selectCount(
                QueryWrapper<ProductEntity>().eq("product_code", productCode)
            ) > 0
        ) {
            throw IllegalArgumentException("商品编码已存在：$productCode")
        }
        if (productMapper.selectCount(
                QueryWrapper<ProductEntity>().eq("osn", osn)
            ) > 0
        ) {
            throw IllegalArgumentException("款号已存在：${request.osn}")
        }

        val entity = ProductEntity(
            productCode = productCode,
            spuId = request.spuId?.trim()?.ifBlank { null },
            name = request.name.trim(),
            osn = osn,
            category = request.category.trim(),
            brandSn = brand.brandSn,
            brandName = brand.brandName,
            supplier = request.supplier.trim(),
            supplierCode = request.supplierCode.trim(),
            marketPrice = request.marketPrice,
            salePrice = request.salePrice,
            status = request.status,
            // 季节由款号自动推导，不再手工维护
            seasons = resolveSeason(osn),
            tags = request.tags,
            replenishable = request.replenishable,
            leadTimeDays = request.leadTimeDays,
            replenishMoq = request.replenishMoq,
            createTime = LocalDateTime.now(),
            creator = "system"
        )
        productMapper.insert(entity)
        if (entity.supplier.isNotBlank()) refreshSupplierCaches()
        return entity.id ?: throw IllegalStateException("商品ID生成失败")
    }

    /**
     * 更新商品（传 null 表示不修改；改编码/款号时校验唯一）
     */
    fun update(id: Long, request: ProductUpdateDTO): Boolean {
        val exist = getById(id) ?: throw IllegalArgumentException("商品不存在：$id")

        val newCode = request.productCode ?: exist.productCode
        if (request.productCode?.isBlank() == true) {
            throw IllegalArgumentException("商品编码(productCode)不能为空")
        }
        if (request.productCode != null && productMapper.selectCount(
                QueryWrapper<ProductEntity>()
                    .eq("product_code", newCode.trim())
                    .ne("id", id)
            ) > 0
        ) {
            throw IllegalArgumentException("商品编码已存在：$newCode")
        }

        val newOsn = request.osn ?: exist.osn
        if (request.osn?.isBlank() == true) {
            throw IllegalArgumentException("款号(osn)不能为空")
        }
        if (request.osn != null && productMapper.selectCount(
                QueryWrapper<ProductEntity>()
                    .eq("osn", newOsn.trim())
                    .ne("id", id)
            ) > 0
        ) {
            throw IllegalArgumentException("款号已存在：$newOsn")
        }

        val brand = request.brandSn?.let { productBrandService.requireBySn(it) }
        request.leadTimeDays?.let { validateLeadTime(it) }
        request.replenishMoq?.let { validateMoq(it) }

        val patch = ProductEntity(
            id = id,
            productCode = newCode.trim(),
            spuId = request.spuId?.trim()?.ifBlank { null } ?: if (request.spuId == null) exist.spuId else null,
            name = request.name ?: exist.name,
            osn = newOsn.trim(),
            category = request.category ?: exist.category,
            brandSn = brand?.brandSn ?: exist.brandSn,
            brandName = brand?.brandName ?: exist.brandName,
            supplier = request.supplier?.trim() ?: exist.supplier,
            supplierCode = request.supplierCode?.trim() ?: exist.supplierCode,
            marketPrice = request.marketPrice ?: exist.marketPrice,
            salePrice = request.salePrice ?: exist.salePrice,
            status = request.status ?: exist.status,
            seasons = resolveSeason(newOsn),
            tags = request.tags ?: exist.tags,
            replenishable = request.replenishable ?: exist.replenishable,
            leadTimeDays = request.leadTimeDays ?: exist.leadTimeDays,
            replenishMoq = request.replenishMoq ?: exist.replenishMoq
        )
        val updated = productMapper.updateById(patch) > 0
        val supplierChanged = request.supplier?.let { it.trim() != exist.supplier } ?: false
        if (updated && supplierChanged) refreshSupplierCaches()
        return updated
    }

    /**
     * 供应商变化后：库存看板维度缓存立即失效，货号供应商映射在事务提交后异步重建。
     */
    private fun refreshSupplierCaches() {
        stockoutForecastCache.invalidate()
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
                override fun afterCommit() {
                    compassSummaryService.refreshSupplierMappingAsync()
                }
            })
        } else {
            compassSummaryService.refreshSupplierMappingAsync()
        }
    }

    /**
     * 批量修改款维度补货属性：只更新传入的字段。
     */
    fun batchPatch(request: ProductBatchPatchDTO): Int {
        if (request.ids.isEmpty()) throw IllegalArgumentException("请选择商品")
        if (request.replenishable == null && request.leadTimeDays == null && request.replenishMoq == null) {
            throw IllegalArgumentException("请选择要修改的补货属性")
        }
        request.leadTimeDays?.let { validateLeadTime(it) }
        request.replenishMoq?.let { validateMoq(it) }
        val update = com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<ProductEntity>()
            .`in`("id", request.ids)
        request.replenishable?.let { update.set("replenishable", it) }
        request.leadTimeDays?.let { update.set("lead_time_days", it) }
        request.replenishMoq?.let { update.set("replenish_moq", it) }
        val changed = productMapper.update(null, update)
        // 是否可补按颜色级维护：款级批量修改后同步全部 SKU，避免编辑页与列表口径不一致
        request.replenishable?.let { flag ->
            val osns = productMapper.selectList(
                QueryWrapper<ProductEntity>().select("osn").`in`("id", request.ids)
            ).map { it.osn }.filter { it.isNotBlank() }
            if (osns.isNotEmpty()) {
                productSkuMapper.update(
                    null,
                    com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<ProductSkuEntity>()
                        .`in`("osn", osns)
                        .set("replenishable", flag)
                )
            }
        }
        return changed
    }

    private fun validateLeadTime(days: Int) {
        if (days < 0 || days > 365) throw IllegalArgumentException("货期需在 0-365 天之间")
    }

    private fun validateMoq(moq: Int) {
        if (moq < 0 || moq > 99999) throw IllegalArgumentException("补货起订量需在 0-99999 之间")
    }

    /**
     * 删除商品（级联删除该款下全部图片与 SKU）
     */
    @Transactional
    fun delete(id: Long): Boolean {
        val exist = getById(id) ?: throw IllegalArgumentException("商品不存在：$id")
        // 设置了独占/保留的款不允许删除
        productLockService.assertDeletable(listOf(exist.osn))
        // 并行删除图片存储文件，大幅提速
        val imageKeys = productImageMapper.selectList(
            QueryWrapper<ProductImageEntity>().eq("osn", exist.osn)
        ).map { it.url }
        imageKeys.parallelStream().forEach { runCatching { fileStorageService.delete(fileStorageService.normalizeKey(it)) } }
        productImageMapper.delete(
            QueryWrapper<ProductImageEntity>().eq("osn", exist.osn)
        )
        productSkuMapper.delete(
            QueryWrapper<ProductSkuEntity>().eq("osn", exist.osn)
        )
        productShopShelfService.deleteByOsns(listOf(exist.osn))
        productMsnPriceService.deleteByOsns(listOf(exist.osn))
        return productMapper.deleteById(id) > 0
    }

    /**
     * 按 ID 查询商品
     */
    fun getById(id: Long): ProductEntity? {
        return productMapper.selectById(id)
    }

    /**
     * 商品详情：商品 + 全部图片（按类型分组）+ SKU + 规格维度
     */
    fun getDetail(id: Long): ProductDetailVO? {
        val product = getById(id) ?: return null
        return buildDetail(product)
    }

    /**
     * 商品分页列表（每个商品附带列表图）
     *
     * @param pageNum  页码（从 1 开始）
     * @param pageSize 每页条数
     * @param name     商品名称（模糊）
     * @param osn      款号（多值，逐项模糊）
     * @param msn      货号（多值，逐项匹配主货号与 SKU 货号）
     * @param category 三级品类（多值，精确）
     * @param brandSn         品牌SN（多值，精确）
     * @param supplier        供应商（多值，精确）
     * @param supplierCode    供应商编码（多值，精确批量筛选）
     * @param status          唯品会 SKU 聚合状态：0-全部下架，1-全部上架，2-部分上架（无 SKU 时回退商品状态）
     * @param aikucunUploaded 是否已上传到爱库存（null-不筛选）
     * @param tags            商品标签（多值，需同时包含全部所选标签）
     */
    fun page(
        pageNum: Long,
        pageSize: Long,
        name: String? = null,
        osn: List<String>? = null,
        msn: List<String>? = null,
        category: List<String>? = null,
        brandSn: List<String>? = null,
        supplier: List<String>? = null,
        supplierCode: List<String>? = null,
        status: Int? = null,
        aikucunUploaded: Boolean? = null,
        tags: List<String>? = null,
        salesTier: List<String>? = null,
        exclusivePlatform: List<String>? = null,
        reservedPlatform: List<String>? = null,
        seasons: List<String>? = null,
        offlineStyle: Boolean? = null,
        clearance: Boolean? = null,
        replenishable: Boolean? = null,
        leadTimeMin: Int? = null,
        leadTimeMax: Int? = null,
        moqMin: Int? = null,
        moqMax: Int? = null,
        sortField: String? = null,
        sortOrder: String? = null
    ): Page<ProductListVO> {
        // 季节由款号推导（库里 seasons 列多为空），先算出命中的款号再交给 SQL 过滤
        val seasonOsns = resolveOsnsBySeasons(seasons)
        if (seasonOsns != null && seasonOsns.isEmpty()) {
            return Page<ProductListVO>(pageNum, pageSize, 0).also { it.records = emptyList() }
        }
        val offlinePrefixes = if (offlineStyle != null) offlineStylePrefixes() else null
        if (offlineStyle == true && offlinePrefixes.isNullOrEmpty()) {
            return Page<ProductListVO>(pageNum, pageSize, 0).also { it.records = emptyList() }
        }
        val wrapper = buildListWrapper(
            name, osn, msn, category, brandSn, supplier, supplierCode, status,
            aikucunUploaded = aikucunUploaded, tags = tags,
            salesTier = salesTier, exclusivePlatform = exclusivePlatform, reservedPlatform = reservedPlatform,
            osnRestrict = seasonOsns, offlineStyle = offlineStyle, offlinePrefixes = offlinePrefixes,
            clearance = clearance,
            replenishable = replenishable,
            leadTimeMin = leadTimeMin, leadTimeMax = leadTimeMax,
            moqMin = moqMin, moqMax = moqMax
        )

        val field = sortField?.trim()
        if (field == null || field !in SORTABLE_FIELDS) {
            val result = productMapper.selectPage(Page<ProductEntity>(pageNum, pageSize), wrapper)
            return assemblePage(result.records, pageNum, pageSize, result.total)
        }

        // 数字维度排序：价格/库存/销量来自多表聚合，逐行写进 SQL 代价高，
        // 这里对全量命中行取轻量实体后内存排序，再只装配当前页。
        val all = productMapper.selectList(wrapper)
        val clearanceNames = productClearanceService.startedPlanNames(all.map { it.osn })
        val sorted = sortProducts(all, field, !sortOrder.equals("desc", ignoreCase = true), clearanceNames.keys)
        val from = ((pageNum - 1).coerceAtLeast(0) * pageSize).coerceAtLeast(0)
        val pageRows = if (from >= sorted.size) {
            emptyList()
        } else {
            val start = from.toInt()
            val end = minOf(start + pageSize, sorted.size.toLong()).toInt()
            sorted.subList(start, end)
        }
        return assemblePage(pageRows, pageNum, pageSize, sorted.size.toLong())
    }

    /**
     * 装配列表 VO：图片、SKU 状态、销量、分层、独占/保留、价格等按 osn 批量取。
     */
    private fun assemblePage(
        records: List<ProductEntity>,
        pageNum: Long,
        pageSize: Long,
        total: Long
    ): Page<ProductListVO> {
        // 批量取封面图（优先列表图 50 号，回退主图 1 号），按 osn 映射
        val listImages = productImageService.listCoverByOsns(records.map { it.osn })
        val rawUrls = listImages.map { it.url }
        val coverUrls = fileStorageService.resolveUrls(rawUrls)
        val thumbUrls = fileStorageService.thumbnailUrls(rawUrls, LIST_THUMB_WIDTH, LIST_THUMB_HEIGHT)
        val imageMap = listImages.mapIndexed { index, image ->
            CoverImage(image, coverUrls[index], thumbUrls[index])
        }.groupBy { it.image.osn }

        // 款级/货号级 SKU 上架状态 + 近 7/30 天平台销量，均按 osn 映射
        val osns = records.map { it.osn }
        val statusMap = productSkuService.listStatusSnapshotsByOsns(osns)
        val salesMap = productSalesStatsService.statsByOsn(osns)
        // 销售分层（用户在列表点「计算销售分层」后落库的结果）
        val tierMap = productSalesTierService.mapByOsns(osns)
        // 独占 / 保留标签
        val lockMap = productLockService.mapByOsns(osns)
        // 清仓标签：已推进计划中审批允许清仓的款
        val clearanceNames = productClearanceService.startedPlanNames(osns)
        val shopOnMap = productShopShelfService.countOnShelfByOsns(osns)
        val aikucunUploadedOsns = aikucunUploadStatusService.uploadedOsns(osns)
        // 款内各货号的含税成本 / 唯品会底价（货号维度，前端聚合展示）
        val priceMap = productMsnPriceService.mapByOsns(osns)
        // 款内全部 SKU 的四项价格（市场价 / 销售价 / 含税成本 / 唯品会底价）
        val skuPriceMap = productSkuService.listPriceSnapshotsByOsns(osns)
        // 线下款判定：货号前缀命中「主仓（线下款）」分仓规则
        val offlinePrefixes = offlineStylePrefixes()

        val vos = records.map { product ->
            // 季节始终按款号推导展示，兼容历史商品上手工填写的旧值
            product.seasons = resolveSeason(product.osn)
            val cover = imageMap[product.osn]?.firstOrNull()
            val snapshot = statusMap[product.osn]
            val skuCount = snapshot?.skuCount ?: 0
            val shopOn = shopOnMap[product.osn] ?: 0
            val skuPrices = skuPriceMap[product.osn] ?: emptyList()
            ProductListVO(
                product = product,
                listImage = cover?.displayUrl,
                listThumb = cover?.thumbUrl,
                listImageId = cover?.image?.id,
                skuStatus = snapshot?.overallStatus ?: product.status,
                replenishable = product.replenishable && (snapshot?.allReplenishable ?: true),
                msnStatuses = snapshot?.msnStatuses ?: emptyList(),
                shelfProductCode = snapshot?.shelfProductCode ?: product.productCode,
                shopStatus = when {
                    skuCount <= 0 || shopOn <= 0 -> 0
                    shopOn >= skuCount -> 1
                    else -> 2
                },
                aikucunUploaded = aikucunUploadStatusService.normalize(product.osn) in aikucunUploadedOsns,
                sales = salesMap[product.osn] ?: ProductSalesVO(),
                salesTier = tierMap[product.osn],
                exclusive = lockMap[product.osn]?.exclusive,
                reserved = lockMap[product.osn]?.reserved ?: emptyList(),
                clearancePlanName = clearanceNames[product.osn],
                msnPrices = priceMap[product.osn] ?: emptyList(),
                skuPrices = skuPrices,
                availableStock = skuPrices.sumOf { it.stock },
                offlineStyle = product.msn?.let { msn ->
                    msn.isNotBlank() && offlinePrefixes.any { msn.trim().startsWith(it) }
                } ?: false
            )
        }
        val voPage = Page<ProductListVO>(pageNum, pageSize, total)
        voPage.records = vos
        return voPage
    }

    /**
     * 导出用商品列表：ids 非空时按勾选导出，否则按筛选条件导出全部匹配商品
     */
    fun listForExport(
        ids: List<Long>? = null,
        name: String? = null,
        osn: List<String>? = null,
        msn: List<String>? = null,
        category: List<String>? = null,
        brandSn: List<String>? = null,
        supplier: List<String>? = null,
        supplierCode: List<String>? = null,
        status: Int? = null,
        salesTier: List<String>? = null,
        exclusivePlatform: List<String>? = null,
        reservedPlatform: List<String>? = null,
        seasons: List<String>? = null,
        offlineStyle: Boolean? = null
    ): List<ProductEntity> {
        val seasonOsns = resolveOsnsBySeasons(seasons)
        if (seasonOsns != null && seasonOsns.isEmpty()) return emptyList()
        val offlinePrefixes = if (offlineStyle != null) offlineStylePrefixes() else null
        if (offlineStyle == true && offlinePrefixes.isNullOrEmpty()) return emptyList()
        return productMapper.selectList(
            buildListWrapper(
                name, osn, msn, category, brandSn, supplier, supplierCode, status, ids,
                salesTier = salesTier, exclusivePlatform = exclusivePlatform, reservedPlatform = reservedPlatform,
                osnRestrict = seasonOsns, offlineStyle = offlineStyle, offlinePrefixes = offlinePrefixes
            )
        ).onEach { it.seasons = resolveSeason(it.osn) }
    }

    /**
     * 货盘表导出：一行一款，直接复用列表装配逻辑（含 SKU 价格、库存、销量、分层、独占/保留）
     */
    fun listForOffering(
        ids: List<Long>? = null,
        name: String? = null,
        osn: List<String>? = null,
        msn: List<String>? = null,
        category: List<String>? = null,
        brandSn: List<String>? = null,
        supplier: List<String>? = null,
        supplierCode: List<String>? = null,
        status: Int? = null,
        salesTier: List<String>? = null,
        exclusivePlatform: List<String>? = null,
        reservedPlatform: List<String>? = null,
        seasons: List<String>? = null,
        offlineStyle: Boolean? = null
    ): List<ProductListVO> {
        val products = listForExport(
            ids = ids, name = name, osn = osn, msn = msn, category = category, brandSn = brandSn,
            supplier = supplier, supplierCode = supplierCode, status = status,
            salesTier = salesTier, exclusivePlatform = exclusivePlatform, reservedPlatform = reservedPlatform,
            seasons = seasons, offlineStyle = offlineStyle
        )
        if (products.isEmpty()) return emptyList()
        val total = products.size.toLong()
        return assemblePage(products, 1, total, total).records
    }

    /**
     * 线下款前缀：分仓配置中归属「主仓（线下款）」的款号前缀（与断货预估同口径）
     */
    private fun offlineStylePrefixes(): List<String> =
        warehousePrefixConfigMapper.selectList(null)
            .map { it.prefix.trim() to it.warehouseName.trim() }
            .filter { (prefix, warehouse) -> prefix.isNotEmpty() && warehouse == OFFLINE_WAREHOUSE }
            .map { it.first }
            .distinct()
            .sortedByDescending { it.length }

    /**
     * 季节选项（筛选下拉）：季节由款号推导，库里无独立列，故按全量款号算出去重
     */
    fun listSeasons(): List<String> {
        val seasons = productMapper.selectList(QueryWrapper<ProductEntity>().select("osn"))
            .map { resolveSeason(it.osn) }
            .filter { it.isNotBlank() }
            .distinct()
        return seasons.sortedWith(
            compareByDescending<String> { it.take(4).toIntOrNull() ?: 0 }
                .thenByDescending { SEASON_ORDER[it.drop(4)] ?: 0 }
        )
    }

    /**
     * 把季节条件翻译成款号集合：命中为空表示筛选后无数据，null 表示未按季节筛选
     */
    private fun resolveOsnsBySeasons(seasons: List<String>?): List<String>? {
        val wanted = normalizeFilterValues(seasons).toSet()
        if (wanted.isEmpty()) return null
        return productMapper.selectList(QueryWrapper<ProductEntity>().select("osn"))
            .map { it.osn }
            .filter { resolveSeason(it) in wanted }
            .distinct()
    }

    /**
     * 数字维度排序：价格 / 库存 / 销量取款内聚合值（价格取最小值，与列表区间展示的左端一致），
     * 空值统一排末尾，同值按 id 倒序保持稳定。
     */
    private fun sortProducts(
        items: List<ProductEntity>,
        field: String,
        asc: Boolean,
        clearanceOsns: Set<String> = emptySet()
    ): List<ProductEntity> {
        if (items.isEmpty()) return items
        val osns = items.map { it.osn }
        val skuPrices = if (field == "costPrice" || field == "floorPrice" || field == "stock") {
            productSkuService.listPriceSnapshotsByOsns(osns)
        } else {
            emptyMap()
        }
        val sales = if (field == "sales7d" || field == "sales30d") {
            productSalesStatsService.statsByOsn(osns)
        } else {
            emptyMap()
        }
        val keyOf: (ProductEntity) -> Double? = when (field) {
            "marketPrice" -> { p -> p.marketPrice.toDouble() }
            "salePrice" -> { p -> p.salePrice.toDouble() }
            "costPrice" -> { p -> skuPrices[p.osn].orEmpty().mapNotNull { it.costPrice }.minOrNull()?.toDouble() }
            "floorPrice" -> { p -> skuPrices[p.osn].orEmpty().mapNotNull { it.floorPrice }.minOrNull()?.toDouble() }
            "stock" -> { p -> skuPrices[p.osn].orEmpty().sumOf { it.stock }.toDouble() }
            "sales7d" -> { p -> sales[p.osn]?.quantity7d?.toDouble() }
            "sales30d" -> { p -> sales[p.osn]?.quantity30d?.toDouble() }
            "createTime" -> { p -> p.createTime?.atZone(java.time.ZoneId.systemDefault())?.toEpochSecond()?.toDouble() }
            else -> { p -> p.updateTime?.atZone(java.time.ZoneId.systemDefault())?.toEpochSecond()?.toDouble() }
        }
        val dir = if (asc) 1 else -1
        return items.sortedWith { a, b ->
            // 清仓款始终置顶，不受当前排序字段影响
            val ca = if (a.osn in clearanceOsns) 0 else 1
            val cb = if (b.osn in clearanceOsns) 0 else 1
            val ka = keyOf(a)
            val kb = keyOf(b)
            val byField = when {
                ka == null && kb == null -> 0
                ka == null -> 1
                kb == null -> -1
                else -> ka.compareTo(kb) * dir
            }
            when {
                ca != cb -> ca.compareTo(cb)
                byField != 0 -> byField
                else -> (b.id ?: 0).compareTo(a.id ?: 0)
            }
        }
    }

    /**
     * 商品三级品类选项（筛选下拉）
     */
    fun listCategories(): List<String> = productMapper.selectDistinctCategories()

    /**
     * 商品标签选项（筛选下拉）：从存量标签 JSON 中汇总去重
     */
    fun listTags(): List<String> {
        val distinct = productMapper.selectDistinctTags()
        val result = linkedSetOf<String>()
        distinct.forEach { raw ->
            val text = raw.trim()
            if (text.isEmpty() || text == "[]") return@forEach
            val parsed = runCatching {
                objectMapper.readValue(text, Array<String>::class.java).toList()
            }.getOrElse {
                // 兼容存量逗号分隔格式
                text.trim('[', ']').split(",").map { it.trim().trim('"') }
            }
            parsed.map { it.trim() }.filter { it.isNotEmpty() }.forEach { result += it }
        }
        return result.sorted().toList()
    }

    /**
     * 供应商选项（字母索引弹窗）：按拼音首字母分组，组内按中文名称排序。
     */
    fun listSuppliers(): List<ProductSupplierVO> {
        val collator = Collator.getInstance(Locale.CHINA)
        return productMapper.selectSupplierPairs()
            .groupBy { it.supplier.trim() }
            .filterKeys { it.isNotEmpty() }
            .map { (name, rows) ->
                ProductSupplierVO(
                    name = name,
                    codes = rows.mapNotNull { it.supplierCode?.trim()?.ifBlank { null } }
                        .distinct()
                        .sorted(),
                    initial = supplierInitial(name)
                )
            }
            .sortedWith(
                compareBy<ProductSupplierVO> { if (it.initial == "#") 1 else 0 }
                    .thenBy { it.initial }
                    .thenComparator { a, b -> collator.compare(a.name, b.name) }
            )
    }

    /**
     * 供应商名称拼音首字母。
     *
     * 中文按 GBK 编码区间映射 A-Z；英文取首字母；其它字符归入 #。
     */
    private fun supplierInitial(name: String): String {
        val first = name.trim().firstOrNull() ?: return "#"
        if (first in 'A'..'Z') return first.toString()
        if (first in 'a'..'z') return first.uppercaseChar().toString()
        if (first.code < 128) return "#"
        val bytes = runCatching { first.toString().toByteArray(charset("GBK")) }.getOrNull()
        if (bytes == null || bytes.size < 2) return "#"
        val code = (bytes[0].toInt() and 0xFF) * 256 + (bytes[1].toInt() and 0xFF)
        return when (code) {
            in 0xB0A1..0xB0C4 -> "A"
            in 0xB0C5..0xB2C0 -> "B"
            in 0xB2C1..0xB4ED -> "C"
            in 0xB4EE..0xB6E9 -> "D"
            in 0xB6EA..0xB7A1 -> "E"
            in 0xB7A2..0xB8C0 -> "F"
            in 0xB8C1..0xB9FD -> "G"
            in 0xB9FE..0xBBF6 -> "H"
            in 0xBBF7..0xBFA5 -> "J"
            in 0xBFA6..0xC0AB -> "K"
            in 0xC0AC..0xC2E7 -> "L"
            in 0xC2E8..0xC4C2 -> "M"
            in 0xC4C3..0xC5B5 -> "N"
            in 0xC5B6..0xC5BD -> "O"
            in 0xC5BE..0xC6D9 -> "P"
            in 0xC6DA..0xC8BA -> "Q"
            in 0xC8BB..0xC8F5 -> "R"
            in 0xC8F6..0xCBF9 -> "S"
            in 0xCBFA..0xCDD9 -> "T"
            in 0xCDDA..0xCEF3 -> "W"
            in 0xCEF4..0xD1B8 -> "X"
            in 0xD1B9..0xD4D0 -> "Y"
            in 0xD4D1..0xD7F9 -> "Z"
            else -> "#"
        }
    }

    /**
     * 批量删除商品（级联删除全部图片与 SKU）
     */
    @Transactional
    fun batchDelete(ids: List<Long>): Int {
        val distinctIds = ids.filter { it > 0 }.distinct()
        if (distinctIds.isEmpty()) return 0

        val products = productMapper.selectList(
            QueryWrapper<ProductEntity>().`in`("id", distinctIds)
        )
        if (products.isEmpty()) return 0

        val osns = products.map { it.osn }.filter { it.isNotBlank() }.distinct()
        // 设置了独占/保留的款不允许删除
        productLockService.assertDeletable(osns)
        if (osns.isNotEmpty()) {
            val imageKeys = productImageMapper.selectList(
                QueryWrapper<ProductImageEntity>().`in`("osn", osns)
            ).map { it.url }
            productImageMapper.delete(QueryWrapper<ProductImageEntity>().`in`("osn", osns))
            productSkuMapper.delete(QueryWrapper<ProductSkuEntity>().`in`("osn", osns))
            productShopShelfService.deleteByOsns(osns)
            productMsnPriceService.deleteByOsns(osns)
            // MD5 内容地址可能被其它商品复用，删除 DB 记录后再按引用情况清理物理文件
            imageKeys.forEach { runCatching { fileStorageService.deleteIfUnused(it) } }
        }
        return productMapper.delete(QueryWrapper<ProductEntity>().`in`("id", distinctIds))
    }

    // ====================== 私有工具 ======================

    private fun buildListWrapper(
        name: String?,
        osn: List<String>?,
        msn: List<String>?,
        category: List<String>?,
        brandSn: List<String>?,
        supplier: List<String>?,
        supplierCode: List<String>?,
        status: Int?,
        ids: List<Long>? = null,
        aikucunUploaded: Boolean? = null,
        tags: List<String>? = null,
        salesTier: List<String>? = null,
        exclusivePlatform: List<String>? = null,
        reservedPlatform: List<String>? = null,
        osnRestrict: List<String>? = null,
        offlineStyle: Boolean? = null,
        offlinePrefixes: List<String>? = null,
        clearance: Boolean? = null,
        replenishable: Boolean? = null,
        leadTimeMin: Int? = null,
        leadTimeMax: Int? = null,
        moqMin: Int? = null,
        moqMax: Int? = null
    ): QueryWrapper<ProductEntity> {
        val wrapper = QueryWrapper<ProductEntity>()
        if (!ids.isNullOrEmpty()) {
            wrapper.`in`("id", ids)
        } else {
            if (!osnRestrict.isNullOrEmpty()) wrapper.`in`("osn", osnRestrict)
            val osnKeywords = normalizeFilterValues(osn)
            val msnKeywords = normalizeFilterValues(msn)
            val categories = normalizeFilterValues(category)
            val brandSns = normalizeFilterValues(brandSn)
            val supplierNames = normalizeFilterValues(supplier)
            val pickedSuppliers = supplierNames.filter { !it.equals(FILTER_NONE, ignoreCase = true) }
            val includeSupplierUnset = supplierNames.size > pickedSuppliers.size
            val supplierCodes = normalizeFilterValues(supplierCode)
            val tagValues = normalizeFilterValues(tags)

            wrapper
                .like(!name.isNullOrBlank(), "name", name?.trim())
                .`in`(categories.isNotEmpty(), "category", categories)
                .`in`(brandSns.isNotEmpty(), "brand_sn", brandSns)
                .`in`(supplierCodes.isNotEmpty(), "supplier_code", supplierCodes)

            // 供应商筛选：NONE 表示未设置，可与具体供应商并选取并集
            if (includeSupplierUnset) {
                wrapper.and { nested ->
                    if (pickedSuppliers.isNotEmpty()) {
                        nested.`in`("supplier", pickedSuppliers).or().eq("supplier", "")
                    } else {
                        nested.eq("supplier", "")
                    }
                }
            } else {
                wrapper.`in`(pickedSuppliers.isNotEmpty(), "supplier", pickedSuppliers)
            }

            // 标签存 JSON 数组（如 ["流量-高效"]），多选时要求同时包含全部所选标签
            tagValues.forEach { tag ->
                wrapper.apply("tags LIKE {0}", "%\"$tag\"%")
            }

            // 状态筛选按 SKU 实际上下架聚合，与列表展示保持一致；无 SKU 时回退商品状态
            if (status != null) {
                wrapper.apply(
                    """
                    (CASE
                        WHEN NOT EXISTS (SELECT 1 FROM product_sku ps WHERE ps.osn = product.osn) THEN product.status
                        WHEN EXISTS (SELECT 1 FROM product_sku ps WHERE ps.osn = product.osn AND ps.status = 1)
                            AND NOT EXISTS (SELECT 1 FROM product_sku ps WHERE ps.osn = product.osn AND (ps.status IS NULL OR ps.status <> 1))
                            THEN 1
                        WHEN NOT EXISTS (SELECT 1 FROM product_sku ps WHERE ps.osn = product.osn AND ps.status = 1) THEN 0
                        ELSE 2
                    END) = {0}
                    """.trimIndent(),
                    status
                )
            }

            // 爱库存上传状态：以平台商品库（aikucun.item.search 同步结果）为准，
            // 发布记录 SUCCESS 不代表商品仍在平台商品库中
            if (aikucunUploaded != null) {
                val exists = """
                    EXISTS (SELECT 1 FROM aikucun_product ap WHERE ap.mer_style_no = product.osn COLLATE utf8mb4_general_ci)
                """.trimIndent()
                wrapper.apply(if (aikucunUploaded) exists else "NOT $exists")
            }

            // 销售分层：1-6 为销量分层，0 表示尚未计算，其余按附加分层标签匹配；多选取并集
            applySalesTierFilter(wrapper, salesTier)
            // 平台独占 / 平台保留：按平台名匹配，NONE 表示未设置
            applyLockFilter(wrapper, "product_exclusive", exclusivePlatform)
            applyLockFilter(wrapper, "product_reserved", reservedPlatform)

            // 清仓款：已推进计划中审批允许清仓的款
            if (clearance != null) {
                wrapper.apply(
                    if (clearance) CLEARANCE_EXISTS_SQL else "NOT $CLEARANCE_EXISTS_SQL"
                )
            }

            // 是否可补：款级可补且全部颜色可补（任一 SKU 不可补即不可补），与列表展示口径一致
            if (replenishable != null) {
                val skuUnreplenishable =
                    "EXISTS (SELECT 1 FROM product_sku ps WHERE ps.osn = product.osn AND ps.replenishable = 0)"
                wrapper.apply(
                    if (replenishable) {
                        "(product.replenishable = 1 AND NOT $skuUnreplenishable)"
                    } else {
                        "(product.replenishable = 0 OR $skuUnreplenishable)"
                    }
                )
            }
            if (leadTimeMin != null) wrapper.ge("lead_time_days", leadTimeMin)
            if (leadTimeMax != null) wrapper.le("lead_time_days", leadTimeMax)
            if (moqMin != null) wrapper.ge("replenish_moq", moqMin)
            if (moqMax != null) wrapper.le("replenish_moq", moqMax)

            // 线下款：货号前缀命中「主仓（线下款）」分仓规则（线上款取反）
            if (offlineStyle != null && !offlinePrefixes.isNullOrEmpty()) {
                val expr = offlinePrefixes.indices.joinToString(" OR ") { "msn LIKE CONCAT({$it}, '%')" }
                wrapper.apply(if (offlineStyle) "($expr)" else "NOT ($expr)", *offlinePrefixes.toTypedArray())
            }

            // 款号支持多值，逐项模糊匹配
            if (osnKeywords.isNotEmpty()) {                wrapper.and { nested ->
                    osnKeywords.forEachIndexed { index, keyword ->
                        if (index > 0) nested.or()
                        nested.like("osn", keyword)
                    }
                }
            }

            // 货号支持多值，逐项匹配商品主货号与款内 SKU 货号
            if (msnKeywords.isNotEmpty()) {
                wrapper.and { nested ->
                    msnKeywords.forEachIndexed { index, keyword ->
                        if (index > 0) nested.or()
                        nested.apply(
                            "(msn LIKE {0} OR EXISTS (SELECT 1 FROM product_sku ps WHERE ps.osn = product.osn AND ps.msn LIKE {0}))",
                            "%$keyword%"
                        )
                    }
                }
            }
        }
        return wrapper.orderByDesc(CLEARANCE_ORDER_SQL).orderByDesc("id")
    }

    private fun normalizeFilterValues(values: List<String>?): List<String> =
        values.orEmpty()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    /**
     * 销售分层筛选。
     *
     * 取值约定：`1`-`6` 为销量分层（爆款/畅销款/平销款/动销款/滞销款/新品），
     * `0` 表示尚未计算分层，其余值按附加分层标签（过季下架款 / 非应季爆款 / 应季款）匹配。
     * 多选取并集：命中任一条件即返回。
     */
    private fun applySalesTierFilter(wrapper: QueryWrapper<ProductEntity>, values: List<String>?) {
        val items = normalizeFilterValues(values)
        if (items.isEmpty()) return

        val levels = items.mapNotNull { it.toIntOrNull() }.filter { it in 0..6 }
        val tagNames = items.filter { it.toIntOrNull() == null }
        val params = mutableListOf<Any>()
        val orParts = mutableListOf<String>()

        val matched = mutableListOf<String>()
        val tierLevels = levels.filter { it > 0 }
        if (tierLevels.isNotEmpty()) {
            // 已在 0..5 内校验，直接拼接不存在注入风险
            matched += "t.tier IN (${tierLevels.joinToString(",")})"
        }
        tagNames.forEach { tag ->
            matched += "t.tags LIKE {${params.size}}"
            params += "%\"$tag\"%"
        }
        if (matched.isNotEmpty()) {
            orParts += "EXISTS (SELECT 1 FROM product_sales_tier t " +
                "WHERE t.osn = product.osn COLLATE $FILTER_COLLATION " +
                "AND (${matched.joinToString(" OR ")}))"
        }
        if (levels.contains(0)) {
            orParts += "NOT EXISTS (SELECT 1 FROM product_sales_tier t0 " +
                "WHERE t0.osn = product.osn COLLATE $FILTER_COLLATION)"
        }
        if (orParts.isEmpty()) return
        wrapper.apply("(${orParts.joinToString(" OR ")})", *params.toTypedArray())
    }

    /**
     * 平台独占 / 平台保留筛选：按平台名匹配，特殊值 `NONE` 表示该款未设置。
     * 多选取并集，例如同时选「天猫」和「NONE」会返回天猫独占款与无独占款。
     */
    private fun applyLockFilter(
        wrapper: QueryWrapper<ProductEntity>,
        table: String,
        values: List<String>?
    ) {
        val items = normalizeFilterValues(values)
        if (items.isEmpty()) return

        val platforms = items.filter { !it.equals(FILTER_NONE, ignoreCase = true) }
        val includeNone = items.any { it.equals(FILTER_NONE, ignoreCase = true) }
        val params = mutableListOf<Any>()
        val orParts = mutableListOf<String>()

        if (platforms.isNotEmpty()) {
            val placeholders = platforms.map { platform ->
                val index = params.size
                params += platform
                "{$index}"
            }
            orParts += "EXISTS (SELECT 1 FROM $table e " +
                "WHERE e.osn = product.osn COLLATE $FILTER_COLLATION " +
                "AND e.platform IN (${placeholders.joinToString(",")}))"
        }
        if (includeNone) {
            orParts += "NOT EXISTS (SELECT 1 FROM $table e0 " +
                "WHERE e0.osn = product.osn COLLATE $FILTER_COLLATION)"
        }
        if (orParts.isEmpty()) return
        wrapper.apply("(${orParts.joinToString(" OR ")})", *params.toTypedArray())
    }

    private fun buildDetail(product: ProductEntity): ProductDetailVO {
        // 季节始终按款号推导展示
        product.seasons = resolveSeason(product.osn)
        // 详情返回该款（osn）全部图片（图片可按 msn 归属，导入图 msn 为空时也要能查到）
        val images = productImageService.listByProduct(product.osn, null)
        // DB 存 storage key（历史数据可能是完整 URL），返回前端时统一解析为可访问 URL
        val urls = fileStorageService.resolveUrls(images.map { it.url })
        images.forEachIndexed { index, image -> image.url = urls[index] }
        val imagesByType = images.groupBy { it.imageType.value }
        // 详情返回该款（osn）全部 SKU：款下各货号(msn)对应不同颜色，按 msn 过滤会只剩一个颜色的 SKU
        val skus = productSkuService.applyAvailableStock(productSkuService.listByProduct(product.osn))
        val colors = skus.map { it.color }.filter { it.isNotBlank() }.distinct()
        val sizes = skus.map { it.size }.filter { it.isNotBlank() }.distinct()
        return ProductDetailVO(
            product = product,
            images = images,
            imagesByType = imagesByType,
            skus = skus,
            colors = colors,
            sizes = sizes
        )
    }
}

/**
 * 款号推导季节：第 2 位为年份、第 3 位为季节（1 春、2 夏、3 秋、4 冬）；
 * XA 开头的款号多一位前缀，年份/季节顺延到第 3、4 位，输出如「2026冬」。
 */
internal fun resolveSeason(osn: String): String {
    val code = osn.trim().uppercase()
    val offset = if (code.startsWith("XA")) 2 else 1
    val yearDigit = code.getOrNull(offset)?.digitToIntOrNull() ?: return ""
    val season = when (code.getOrNull(offset + 1)) {
        '1' -> "春"
        '2' -> "夏"
        '3' -> "秋"
        '4' -> "冬"
        else -> return ""
    }
    val currentYear = java.time.Year.now().value
    var year = currentYear / 10 * 10 + yearDigit
    // 款号只保留一位年份：跨十年时按最近十年解释
    if (year > currentYear + 1) year -= 10
    return "$year$season"
}

/** 列表缩略图按 2 倍显示尺寸（95×120）生成 */
private const val LIST_THUMB_WIDTH = 190
private const val LIST_THUMB_HEIGHT = 240

/**
 * 分层/独占/保留子查询与 product.osn 比较时显式指定排序规则：
 * product 表是 utf8mb4_general_ci，这几张新表是 utf8mb4_0900_ai_ci，不统一会报 Illegal mix of collations。
 */
private const val FILTER_COLLATION = "utf8mb4_0900_ai_ci"

/** 平台独占/保留筛选中表示「未设置」的特殊值 */
private const val FILTER_NONE = "NONE"

/** 清仓款：已推进计划中审批允许清仓的款 */
private const val CLEARANCE_EXISTS_SQL =
    "EXISTS (SELECT 1 FROM product_clearance_plan_style cps " +
        "JOIN product_clearance_plan cp ON cp.id = cps.plan_id " +
        "WHERE cps.osn = product.osn AND cps.status = 1 AND cp.status = 3)"

/** 列表默认排序：清仓款置顶 */
private const val CLEARANCE_ORDER_SQL =
    "(EXISTS (SELECT 1 FROM product_clearance_plan_style cps " +
        "JOIN product_clearance_plan cp ON cp.id = cps.plan_id " +
        "WHERE cps.osn = product.osn AND cps.status = 1 AND cp.status = 3))"

/** 列表可排序的数字维度（白名单，前端表头 prop 与之一致） */
private val SORTABLE_FIELDS = setOf(
    "marketPrice", "salePrice", "costPrice", "floorPrice", "stock",
    "sales7d", "sales30d", "createTime", "updateTime"
)

/** 季节排序权重：同年内按春 → 冬 */
private val SEASON_ORDER = mapOf("春" to 1, "夏" to 2, "秋" to 3, "冬" to 4)

/** 分仓配置中代表线下款的仓名 */
private const val OFFLINE_WAREHOUSE = "主仓（线下款）"

/** 列表封面图：原图地址 + 缩略图地址 */
private data class CoverImage(
    val image: ProductImageEntity,
    val displayUrl: String,
    val thumbUrl: String
)
