package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.aikucun.service.AikucunUploadStatusService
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
    private val aikucunUploadStatusService: AikucunUploadStatusService,
    private val fileStorageService: FileStorageService,
    private val productMsnPriceService: ProductMsnPriceService,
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
        return productMapper.updateById(patch) > 0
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
        return productMapper.update(null, update)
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
        tags: List<String>? = null
    ): Page<ProductListVO> {
        val wrapper = buildListWrapper(
            name, osn, msn, category, brandSn, supplier, supplierCode, status,
            aikucunUploaded = aikucunUploaded, tags = tags
        )
        val page = Page<ProductEntity>(pageNum, pageSize)
        val result = productMapper.selectPage(page, wrapper)

        // 批量取封面图（优先列表图 50 号，回退主图 1 号），按 osn 映射
        val listImages = productImageService.listCoverByOsns(result.records.map { it.osn })
        val rawUrls = listImages.map { it.url }
        val coverUrls = fileStorageService.resolveUrls(rawUrls)
        val thumbUrls = fileStorageService.thumbnailUrls(rawUrls, LIST_THUMB_WIDTH, LIST_THUMB_HEIGHT)
        val imageMap = listImages.mapIndexed { index, image ->
            CoverImage(image, coverUrls[index], thumbUrls[index])
        }.groupBy { it.image.osn }

        // 款级/货号级 SKU 上架状态 + 近 7/30 天平台销量，均按 osn 映射
        val osns = result.records.map { it.osn }
        val statusMap = productSkuService.listStatusSnapshotsByOsns(osns)
        val salesMap = productSalesStatsService.statsByOsn(osns)
        val shopOnMap = productShopShelfService.countOnShelfByOsns(osns)
        val aikucunUploadedOsns = aikucunUploadStatusService.uploadedOsns(osns)
        // 款内各货号的含税成本 / 唯品会底价（货号维度，前端聚合展示）
        val priceMap = productMsnPriceService.mapByOsns(osns)
        // 款内全部 SKU 的四项价格（市场价 / 销售价 / 含税成本 / 唯品会底价）
        val skuPriceMap = productSkuService.listPriceSnapshotsByOsns(osns)

        val vos = result.records.map { product ->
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
                msnStatuses = snapshot?.msnStatuses ?: emptyList(),
                shelfProductCode = snapshot?.shelfProductCode ?: product.productCode,
                shopStatus = when {
                    skuCount <= 0 || shopOn <= 0 -> 0
                    shopOn >= skuCount -> 1
                    else -> 2
                },
                aikucunUploaded = aikucunUploadStatusService.normalize(product.osn) in aikucunUploadedOsns,
                sales = salesMap[product.osn] ?: ProductSalesVO(),
                msnPrices = priceMap[product.osn] ?: emptyList(),
                skuPrices = skuPrices,
                availableStock = skuPrices.sumOf { it.stock }
            )
        }
        val voPage = Page<ProductListVO>(pageNum, pageSize, result.total)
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
        status: Int? = null
    ): List<ProductEntity> {
        return productMapper.selectList(
            buildListWrapper(name, osn, msn, category, brandSn, supplier, supplierCode, status, ids)
        ).onEach { it.seasons = resolveSeason(it.osn) }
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
        tags: List<String>? = null
    ): QueryWrapper<ProductEntity> {
        val wrapper = QueryWrapper<ProductEntity>()
        if (!ids.isNullOrEmpty()) {
            wrapper.`in`("id", ids)
        } else {
            val osnKeywords = normalizeFilterValues(osn)
            val msnKeywords = normalizeFilterValues(msn)
            val categories = normalizeFilterValues(category)
            val brandSns = normalizeFilterValues(brandSn)
            val supplierNames = normalizeFilterValues(supplier)
            val supplierCodes = normalizeFilterValues(supplierCode)
            val tagValues = normalizeFilterValues(tags)

            wrapper
                .like(!name.isNullOrBlank(), "name", name?.trim())
                .`in`(categories.isNotEmpty(), "category", categories)
                .`in`(brandSns.isNotEmpty(), "brand_sn", brandSns)
                .`in`(supplierNames.isNotEmpty(), "supplier", supplierNames)
                .`in`(supplierCodes.isNotEmpty(), "supplier_code", supplierCodes)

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

            // 款号支持多值，逐项模糊匹配
            if (osnKeywords.isNotEmpty()) {
                wrapper.and { nested ->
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
        return wrapper.orderByDesc("id")
    }

    private fun normalizeFilterValues(values: List<String>?): List<String> =
        values.orEmpty()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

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
private fun resolveSeason(osn: String): String {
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

/** 列表封面图：原图地址 + 缩略图地址 */
private data class CoverImage(
    val image: ProductImageEntity,
    val displayUrl: String,
    val thumbUrl: String
)
