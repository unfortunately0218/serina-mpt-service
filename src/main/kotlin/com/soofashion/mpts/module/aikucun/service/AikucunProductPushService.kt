package com.soofashion.mpts.module.aikucun.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.aikucun.client.AikucunApiException
import com.soofashion.mpts.module.aikucun.client.AikucunClient
import com.soofashion.mpts.module.aikucun.config.AikucunConfigStore
import com.soofashion.mpts.module.aikucun.dao.AikucunPublishRecordMapper
import com.soofashion.mpts.module.aikucun.dto.ForbiddenCheckResult
import com.soofashion.mpts.module.aikucun.dto.GroupResult
import com.soofashion.mpts.module.aikucun.dto.ImageResult
import com.soofashion.mpts.module.aikucun.dto.PriceOverrides
import com.soofashion.mpts.module.aikucun.dto.PublishResult
import com.soofashion.mpts.module.aikucun.dto.PushOverrides
import com.soofashion.mpts.module.aikucun.dto.SkuResult
import com.soofashion.mpts.module.aikucun.dto.UploadPlanResult
import com.soofashion.mpts.module.aikucun.entity.AikucunPublishRecordEntity
import com.soofashion.mpts.module.product.entity.ProductEntity
import com.soofashion.mpts.module.product.entity.ProductImageEntity
import com.soofashion.mpts.module.product.entity.ProductSkuEntity
import com.soofashion.mpts.module.product.service.ProductImageService
import com.soofashion.mpts.module.product.service.ProductLockService
import com.soofashion.mpts.module.product.service.ProductService
import com.soofashion.mpts.module.product.service.ProductSkuService
import com.soofashion.mpts.module.storage.service.FileStorageService
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDateTime

/**
 * 爱库存商品发布核心：本地 款/货/颜色/尺码 -> aikucun.item.addProduct(id=225) 映射、
 * 图片上传、preflight 校验、发布、重试、发布记录。
 */
@Service
class AikucunProductPushService(
    private val productService: ProductService,
    private val productImageService: ProductImageService,
    private val productSkuService: ProductSkuService,
    private val cfg: AikucunConfigStore,
    private val authService: AikucunAuthService,
    private val catalogService: AikucunCatalogService,
    private val imageService: AikucunImageService,
    private val client: AikucunClient,
    private val publishRecordMapper: AikucunPublishRecordMapper,
    private val forbiddenWordService: AikucunForbiddenWordService,
    private val productLockService: ProductLockService,
    private val objectMapper: ObjectMapper,
    private val fileStorageService: FileStorageService
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // ====================== 对外入口 ======================

    /** 预检查：只做本地装配与校验，不上传/不提交 */
    fun preflight(productId: Long, overrides: PushOverrides?, operator: String): PublishResult {
        checkConfigured()
        val product = productService.getById(productId)
            ?: throw AikucunBizException("商品不存在: $productId")
        // 独占款且独占平台不是爱库存时，禁止上传
        productLockService.aikucunBlockReason(product.osn)?.let { throw AikucunBizException(it) }
        val a = assemble(productId, overrides, operator, upload = false)
        return a.toResult(
            success = a.errors.isEmpty(),
            status = AikucunPublishRecordEntity.STATUS_PENDING,
            itemCode = null,
            recordId = null
        )
    }

    /** 将要上传的图片清单 + 违禁词检查（不上传、不校验类目属性），用于发布弹窗预览 */
    fun uploadPlan(productId: Long, overrides: PushOverrides?): UploadPlanResult {
        checkConfigured()
        val product = productService.getById(productId)
            ?: throw AikucunBizException("商品不存在: $productId")
        productLockService.aikucunBlockReason(product.osn)?.let { throw AikucunBizException(it) }
        val images = planUploadImages(product, overrides)
        return UploadPlanResult(images, forbiddenWordService.check(product, overrides, images))
    }

    /** 正式发布 */
    fun publish(productId: Long, overrides: PushOverrides?, operator: String): PublishResult {
        checkConfigured()
        val product = productService.getById(productId)
            ?: throw AikucunBizException("商品不存在: $productId")
        productLockService.aikucunBlockReason(product.osn)?.let { throw AikucunBizException(it) }
        val planned = planUploadImages(product, overrides)
        val forbiddenCheck = forbiddenWordService.check(product, overrides, planned)
        if (!forbiddenCheck.passed) {
            val a = Assembly(product, operator, overrides, mutableMapOf())
            a.forbiddenCheck = forbiddenCheck
            a.imageResults.addAll(planned)
            a.imageCount = planned.size
            val detail = forbiddenCheck.textHits
                .map { "文本[${it.field}]命中「${it.word}」" }
                .plus(
                    forbiddenCheck.imageHits
                        .filter { it.hits.isNotEmpty() }
                        .map { "图片[${it.sceneName ?: "未知场景"}]命中「${it.hits.joinToString("、")}」" }
                )
                .take(8)
                .joinToString("；")
            a.errors.add("违禁词检查未通过：$detail")
            val rec = saveRecord(
                a,
                AikucunPublishRecordEntity.STATUS_FAILED,
                null,
                null,
                a.errors.joinToString("; ")
            )
            return a.toResult(
                false,
                AikucunPublishRecordEntity.STATUS_FAILED,
                null,
                rec.id,
                "违禁词检查未通过"
            )
        }
        val a = assemble(productId, overrides, operator, upload = true)
        a.forbiddenCheck = forbiddenCheck
        if (a.errors.isNotEmpty()) {
            val rec = saveRecord(a, AikucunPublishRecordEntity.STATUS_FAILED, null, null, a.errors.joinToString("; "))
            return a.toResult(false, AikucunPublishRecordEntity.STATUS_FAILED, null, rec.id, "本地校验未通过")
        }
        return try {
            log.info("aikucun addProduct 请求体 productId={}: {}", productId, objectMapper.writeValueAsString(a.body))
            val node = client.jsonPost("aikucun.item.addProduct", a.body, authService.currentToken())
            val itemCode = node.get("data")?.get("itemCode")?.asText()
            val rec = saveRecord(a, AikucunPublishRecordEntity.STATUS_SUCCESS, itemCode, node.toString(), null)
            a.toResult(true, AikucunPublishRecordEntity.STATUS_SUCCESS, itemCode, rec.id, "发布成功")
        } catch (e: AikucunApiException) {
            log.error("aikucun 发布失败 productId={}", productId, e)
            val rec = saveRecord(a, AikucunPublishRecordEntity.STATUS_FAILED, null, e.raw, e.message)
            a.toResult(false, AikucunPublishRecordEntity.STATUS_FAILED, null, rec.id, e.message)
        }
    }

    /** 按记录重试（基于当前商品数据重新装配，已上传图 fileId 进程内复用） */
    fun retry(recordId: Long, operator: String): PublishResult {
        checkConfigured()
        val rec = publishRecordMapper.selectById(recordId)
            ?: throw AikucunBizException("发布记录不存在: $recordId")
        val pid = rec.productId ?: throw AikucunBizException("该记录缺少 productId")
        return publish(pid, null, operator)
    }

    // ====================== 记录查询 ======================

    fun pageRecords(
        pageNum: Long,
        pageSize: Long,
        productId: Long?,
        osn: String?,
        status: String?
    ): Page<AikucunPublishRecordEntity> {
        val wrapper = QueryWrapper<AikucunPublishRecordEntity>()
            .eq(productId != null, "product_id", productId)
            .like(!osn.isNullOrBlank(), "osn", osn)
            .eq(!status.isNullOrBlank(), "status", status)
            .orderByDesc("id")
        return publishRecordMapper.selectPage(Page(pageNum, pageSize), wrapper)
    }

    fun getRecord(id: Long): AikucunPublishRecordEntity? = publishRecordMapper.selectById(id)

    fun latestByProductId(productId: Long): AikucunPublishRecordEntity? =
        publishRecordMapper.selectList(
            QueryWrapper<AikucunPublishRecordEntity>()
                .eq("product_id", productId)
                .orderByDesc("id")
                .last("LIMIT 1")
        ).firstOrNull()

    // ====================== 装配 ======================

    private fun checkConfigured() {
        if (!cfg.enabled()) {
            throw AikucunBizException("请先在系统配置「爱库存」中开启总开关 aikucun.enabled 并保存")
        }
        if (cfg.appId().isBlank() || cfg.appSecret().isBlank()) {
            throw AikucunBizException("请先在系统配置「爱库存」中填写 AppID/AppSecret 并保存开启")
        }
    }

    private class Assembly(
        val product: ProductEntity,
        val operator: String,
        val overrides: PushOverrides?,
        val body: MutableMap<String, Any?>,
        val imageResults: MutableList<ImageResult> = java.util.Collections.synchronizedList(mutableListOf()),
        val skuResults: MutableList<SkuResult> = mutableListOf(),
        val groupResults: MutableList<GroupResult> = mutableListOf(),
        val warnings: MutableList<String> = mutableListOf(),
        val errors: MutableList<String> = mutableListOf()
    ) {
        var brandId: String = ""
        var categoryCode: String = ""
        var productTypeCode: String = ""
        @Volatile var imageCount: Int = 0
        var skuCount: Int = 0
        var forbiddenCheck: ForbiddenCheckResult? = null
        
        fun incrementImageCount() {
            synchronized(this) { imageCount++ }
        }
    }

    /**
     * 计算将上传的图片集合（与 assemble 的选图口径一致），
     * 用于发布弹窗预览与发布前违禁词检查，不触发任何平台调用。
     */
    private fun planUploadImages(product: ProductEntity, overrides: PushOverrides?): List<ImageResult> {
        val osn = product.osn
        val images = productImageService.listByProduct(osn, null)
        val skus = productSkuService.listByProduct(osn)
        val eff = images.map { it to effectiveMsn(it, osn) }
        val effMsnMap = eff.associate { it.first.id to it.second }
        val topImages = eff.filter { it.second == null }.map { it.first }
        val msnImages = eff.filter { it.second != null }

        val topMainFromStyle = topImages.filter { it.imageType == ProductImageEntity.ImageType.MAIN }
            .sortedWith(compareBy({ it.position }, { it.id }))
        val topMain = if (topMainFromStyle.isNotEmpty()) {
            topMainFromStyle
        } else {
            val firstColorMains = msnImages.filter { it.first.imageType == ProductImageEntity.ImageType.MAIN }
            val firstMsn = firstColorMains.map { it.second }.distinct().firstOrNull()
            firstColorMains.filter { it.second == firstMsn }
                .map { it.first }
                .sortedWith(compareBy({ it.position }, { it.id }))
        }.take(6)

        val allDetailImages = eff.filter { it.first.imageType == ProductImageEntity.ImageType.DETAIL }
        val styleLevelDetail = allDetailImages.filter { it.second == null }
            .map { it.first }
            .distinctBy { it.id }
            .sortedWith(compareBy({ it.position }, { it.id }))
        val allDetail = if (styleLevelDetail.isNotEmpty()) {
            styleLevelDetail
        } else {
            val firstColorMsn = allDetailImages.map { it.second }.filter { it != null }.distinct().firstOrNull()
            if (firstColorMsn != null) {
                allDetailImages.filter { it.second == firstColorMsn }
                    .map { it.first }
                    .distinctBy { it.id }
                    .sortedWith(compareBy({ it.position }, { it.id }))
            } else emptyList()
        }
        val detail = allDetail.distinctBy { it.url }
        val hangtag = topImages.firstOrNull { it.imageType == ProductImageEntity.ImageType.HANGTAG }

        val planned = LinkedHashMap<String, ImageResult>()
        fun add(img: ProductImageEntity, scene: String) {
            val url = fileStorageService.resolveUrl(img.url) ?: img.url
            planned.putIfAbsent(
                url,
                ImageResult(
                    localUrl = url,
                    sceneName = scene,
                    ok = true,
                    id = img.id,
                    msn = effMsnMap[img.id]
                )
            )
        }

        topMain.forEach { add(it, "mainpic") }
        detail.forEach { add(it, "detailpic") }
        hangtag?.let { add(it, "mainpic") }

        skus.groupBy { it.color }.forEach { (color, groupSkus) ->
            if (color.isBlank()) return@forEach
            val candidateMsns = groupSkus.mapNotNull { it.msn?.trim()?.ifBlank { null } }.distinct()
            val overrideMsn = overrides?.colorMsn?.get(color)
            msnImages.filter { pair ->
                val m = pair.second
                m != null && (m in candidateMsns || (overrideMsn != null && m == overrideMsn)) &&
                    (pair.first.imageType == ProductImageEntity.ImageType.MAIN ||
                        pair.first.imageType == ProductImageEntity.ImageType.LIST)
            }.map { it.first }
                .sortedWith(compareBy({ it.position }, { it.id }))
                .forEach { add(it, "mainpic") }
        }

        overrides?.sizeImage?.let { si ->
            if (si.imageId != null) {
                images.firstOrNull { it.id == si.imageId }?.let { add(it, "detailpic") }
            } else if (!si.key.isNullOrBlank()) {
                val url = fileStorageService.resolveUrl(si.key!!) ?: si.key!!
                planned.putIfAbsent(url, ImageResult(url, "detailpic", null, true))
            }
        }

        return planned.values.toList()
    }

    private fun assemble(productId: Long, overrides: PushOverrides?, operator: String, upload: Boolean): Assembly {
        val product = productService.getById(productId)
            ?: throw AikucunBizException("商品不存在: $productId")
        val osn = product.osn
        val a = Assembly(product, operator, overrides, mutableMapOf())

        // 必填三件套：overrides 优先，否则取系统默认；缺了进 errors
        a.brandId = overrides?.brandId?.takeIf { it.isNotBlank() } ?: cfg.defaultBrandId()
        a.categoryCode = overrides?.categoryCode?.takeIf { it.isNotBlank() } ?: cfg.defaultCategoryCode()
        a.productTypeCode = overrides?.productTypeCode?.takeIf { it.isNotBlank() } ?: cfg.defaultProductTypeCode()
        if (a.brandId.isBlank()) a.errors.add("缺少 brandId：请在发布参数或系统默认配置中指定")
        if (a.categoryCode.isBlank()) a.errors.add("缺少 categoryCode：请在发布参数或系统默认配置中指定")
        if (a.productTypeCode.isBlank()) a.errors.add("缺少 productTypeCode：请在发布参数或系统默认配置中指定")

        val images = productImageService.listByProduct(osn, null)
        val skus = productSkuService.listByProduct(osn)
        if (skus.isEmpty()) a.errors.add("该商品没有任何 SKU")

        // 计算每张图的 effectiveMsn
        val eff = images.map { it to effectiveMsn(it, osn) }
        val effMsnMap = eff.associate { it.first.id to it.second }
        val topImages = eff.filter { it.second == null }.map { it.first }
        val msnImages = eff.filter { it.second != null }

        // 款级主图：优先款号图 MAIN，没有则取第一颜色 MAIN，超 6 张截取
        val topMainFromStyle = topImages.filter { it.imageType == ProductImageEntity.ImageType.MAIN }
            .sortedWith(compareBy({ it.position }, { it.id }))
        val topMain = if (topMainFromStyle.isNotEmpty()) {
            topMainFromStyle
        } else {
            val firstColorMains = msnImages.filter { it.first.imageType == ProductImageEntity.ImageType.MAIN }
            val firstMsn = firstColorMains.map { it.second }.distinct().firstOrNull()
            firstColorMains.filter { it.second == firstMsn }
                .map { it.first }
                .sortedWith(compareBy({ it.position }, { it.id }))
        }.take(6)
        if (topMain.isEmpty()) {
            a.errors.add("缺少款级主图：款号图和所有颜色均无主图（MAIN）")
        } else if (topMain.size > 6) {
            a.warnings.add("款级主图超过 6 张，已截取前 6 张")
        }

        // 详情图：优先款级详情图（msn=null），否则取第一个颜色的详情图
        val allDetailImages = eff.filter { it.first.imageType == ProductImageEntity.ImageType.DETAIL }
        val styleLevelDetail = allDetailImages.filter { it.second == null }
            .map { it.first }
            .distinctBy { it.id }
            .sortedWith(compareBy({ it.position }, { it.id }))
        val allDetail = if (styleLevelDetail.isNotEmpty()) {
            log.info("款级详情图 ${styleLevelDetail.size} 张, ids={}", styleLevelDetail.map { it.id })
            styleLevelDetail
        } else {
            // 取第一个颜色的详情图
            val firstColorMsn = allDetailImages.map { it.second }.filter { it != null }.distinct().firstOrNull()
            if (firstColorMsn != null) {
                val colorDetails = allDetailImages.filter { it.second == firstColorMsn }
                    .map { it.first }
                    .distinctBy { it.id }
                    .sortedWith(compareBy({ it.position }, { it.id }))
                log.info("颜色[$firstColorMsn]详情图 ${colorDetails.size} 张, ids={}", colorDetails.map { it.id })
                colorDetails
            } else {
                log.info("无详情图")
                emptyList()
            }
        }
        // 按 URL 二次去重（同一物理文件可能被多次添加为不同记录）
        val dedupedDetail = allDetail.distinctBy { it.url }
        if (dedupedDetail.size < allDetail.size) {
            log.warn("详情图按URL去重: ${allDetail.size} -> ${dedupedDetail.size}")
        }

        // 吊牌首张
        val hangtag = topImages.firstOrNull { it.imageType == ProductImageEntity.ImageType.HANGTAG }

        // 类目属性（一次性获取，复用于销售属性和基本属性）
        val categorySchema = if (a.categoryCode.isNotBlank()) {
            try {
                catalogService.listProperties(a.categoryCode)
            } catch (e: Exception) {
                a.warnings.add("拉取类目属性失败：${e.message}")
                tools.jackson.databind.node.ArrayNode(tools.jackson.databind.node.JsonNodeFactory.instance)
            }
        } else tools.jackson.databind.node.ArrayNode(tools.jackson.databind.node.JsonNodeFactory.instance)

        // 销售属性（颜色/尺码）propertyCode
        val (colorProp, sizeProp) = if (a.categoryCode.isNotBlank()) {
            catalogService.resolveSalesPropsFromSchema(categorySchema)
        } else null to null

        // 按颜色分组 SKU
        val colorGroups = skus.groupBy { it.color }
        val distinctColors = colorGroups.keys.filter { it.isNotBlank() }.toList()
        val distinctSizes = skus.map { it.size }.filter { it.isNotBlank() }.distinct()

        // 上传/校验图片
        val token = authService.currentToken()
        fun procImg(img: ProductImageEntity, sceneName: String, fileTag: String? = null): String? {
            val url = fileStorageService.resolveUrl(img.url) ?: img.url
            val imgMsn = effMsnMap[img.id]
            val result = try {
                if (upload) {
                    val fid = imageService.upload(img.url, sceneName, fileTag, token)
                    ImageResult(url, sceneName, fid, true, id = img.id, msn = imgMsn)
                } else {
                    ImageResult(url, sceneName, null, true, id = img.id, msn = imgMsn)
                }
            } catch (e: Exception) {
                ImageResult(url, sceneName, null, false, e.message, id = img.id, msn = imgMsn)
            }
            a.imageResults.add(result)
            a.incrementImageCount()
            return result.fileId
        }

        // 款级主图 resourceIds（并行上传，保持原始顺序）
        val topMainIds = if (upload) {
            val results = arrayOfNulls<String>(topMain.size)
            topMain.withIndex().toList().parallelStream().forEach { (idx, img) ->
                results[idx] = procImg(img, "mainpic")
            }
            results.filterNotNull()
        } else {
            topMain.mapNotNull { procImg(it, "mainpic") }
        }
        // 详情图（并行上传，保持原始顺序），记录 imageId -> fileId 映射以便尺码图复用
        val detailIdMap = mutableMapOf<Long, String>()
        val detailIds = if (upload) {
            val results = arrayOfNulls<String>(dedupedDetail.size)
            dedupedDetail.withIndex().toList().parallelStream().forEach { (idx, img) ->
                val fid = procImg(img, "detailpic")
                results[idx] = fid
                val imgId = img.id
                if (fid != null && imgId != null) {
                    synchronized(detailIdMap) { detailIdMap[imgId] = fid }
                }
            }
            results.filterNotNull()
        } else {
            dedupedDetail.mapNotNull { img ->
                val fid = procImg(img, "detailpic")
                val imgId = img.id
                if (fid != null && imgId != null) detailIdMap[imgId] = fid
                fid
            }
        }
        log.info("详情图上传完成: detailIds.size=${detailIds.size}, distinct=${detailIds.distinct().size}, ids=$detailIds")
        // 吊牌 -> swingTag mainpic
        val swingTagId = hangtag?.let { procImg(it, "mainpic", "swingTag") }

        // 尺码图：imageId 从本商品图片集合找图上传；key 直接用 storageKey 上传
        var sizeImageResId: String? = null
        overrides?.sizeImage?.let { si ->
            sizeImageResId = try {
                when {
                    si.imageId != null -> {
                        val img = images.firstOrNull { it.id == si.imageId }
                        if (img == null) {
                            a.warnings.add("指定的尺码图 imageId=${si.imageId} 不在本商品图片集合中")
                            null
                        } else {
                            // 如果该图已作为详情图上传，复用 fileId
                            detailIdMap[img.id] ?: procImg(img, "detailpic")
                        }
                    }
                    !si.key.isNullOrBlank() -> {
                        val keyUrl = fileStorageService.resolveUrl(si.key!!) ?: si.key!!
                        if (upload) {
                            val fid = imageService.upload(si.key!!, "detailpic", null, token)
                            a.imageResults.add(ImageResult(keyUrl, "detailpic", fid, true))
                            a.imageCount++
                            fid
                        } else {
                            a.imageResults.add(ImageResult(keyUrl, "detailpic", null, imageService.readable(si.key!!)))
                            a.imageCount++
                            null
                        }
                    }
                    else -> null
                }
            } catch (e: Exception) {
                val localUrl = si.key?.let { fileStorageService.resolveUrl(it) ?: it } ?: ("image#" + si.imageId)
                a.imageResults.add(
                    ImageResult(localUrl, "detailpic", null, false, e.message)
                )
                null
            }
        }

        if (overrides?.sizeImage == null) {
            a.errors.add("缺少尺码图：必须指定尺码图")
        } else if (sizeImageResId == null && upload) {
            val sizeErr = a.imageResults.lastOrNull { it.sceneName == "detailpic" && !it.ok }?.error
            a.errors.add("尺码图上传失败${sizeErr?.let { "：$it" } ?: ""}")
        }

        // 组装 productGroupList
        val groupBody = mutableListOf<Map<String, Any?>>()
        val usedColorNos = mutableSetOf<String>()
        for (color in distinctColors) {
            val groupSkus = colorGroups[color]!!.sortedWith(compareBy({ it.size }, { it.id }))
            val candidateMsns = groupSkus.mapNotNull { it.msn?.trim()?.ifBlank { null } }.distinct()

            // 检查一个颜色是否对应多个货号
            if (candidateMsns.size > 1) {
                a.warnings.add("颜色[$color]对应了多个货号 ${candidateMsns.joinToString(", ")}，取第一个")
            }

            // 爱库存「色号」（merchantMainPropertyNo）= 货号去掉款号前缀，而非完整货号
            val resolvedColorNo = overrides?.colorMsn?.get(color)?.takeIf { it.isNotBlank() }
                ?: candidateMsns.firstOrNull()?.let { colorNoOf(it, osn) }
                ?: product.msn?.trim()?.ifBlank { null }?.let { colorNoOf(it, osn) }
                ?: color.also { a.warnings.add("颜色[$color]未能从货号确定色号，兜底为颜色名 $it") }

            // 检查色号是否重复，如果重复则改用颜色名
            var finalColorNo = resolvedColorNo
            if (finalColorNo in usedColorNos) {
                finalColorNo = color.also {
                    a.warnings.add("颜色[$color]的色号[$resolvedColorNo]重复，改用颜色名: $it")
                }
            }
            usedColorNos.add(finalColorNo)

            // 该货号色号图：effectiveMsn 命中 candidateMsns 或 overrides 指定值
            val overrideMsn = overrides?.colorMsn?.get(color)
            val picImages = msnImages.filter { pair ->
                val m = pair.second
                m != null && (m in candidateMsns || (overrideMsn != null && m == overrideMsn)) &&
                    (pair.first.imageType == ProductImageEntity.ImageType.MAIN ||
                        pair.first.imageType == ProductImageEntity.ImageType.LIST)
            }.map { it.first }.sortedWith(compareBy({ it.position }, { it.id }))
            if (picImages.size !in 4..6) {
                a.warnings.add("颜色[$color]色号图期望 4-6 张，当前 ${picImages.size} 张")
            }
            val picIds = picImages.mapNotNull { procImg(it, "mainpic") }

            // SKU 列表
            val skuBody = mutableListOf<Map<String, Any?>>()
            val groupWarns = mutableListOf<String>()
            for (sku in groupSkus) {
                val (supply, crossed, low) = calcPrices(sku, overrides?.price)
                val skuPriceMap = mutableMapOf<String, String>(
                    "supplyPrice" to supply.toPlainString(),
                    "crossedPrice" to crossed.toPlainString(),
                    "retailPrice" to sku.salePrice.setScale(1, RoundingMode.HALF_UP).toPlainString()
                )
                low?.let { skuPriceMap["lowPrice"] = it.toPlainString() }
                val skuProps = mutableListOf<Map<String, Any?>>()
                // 颜色销售属性
                colorProp?.let { cp ->
                    val warn = checkValueAllowed(cp.propertyName, color, cp.allowCustom, cp.allowedValues)
                    if (warn != null) groupWarns.add(warn)
                    skuProps += mapOf(
                        "propertyCode" to cp.propertyCode,
                        "propertyType" to "SALES_PROPERTY",
                        "propertyValue" to color
                    )
                }
                // 尺码销售属性
                sizeProp?.let { sp ->
                    val warn = checkValueAllowed(sp.propertyName, sku.size, sp.allowCustom, sp.allowedValues)
                    if (warn != null) groupWarns.add(warn)
                    skuProps += mapOf(
                        "propertyCode" to sp.propertyCode,
                        "propertyType" to "SALES_PROPERTY",
                        "propertyValue" to sku.size
                    )
                }
                val skuEntry = mutableMapOf<String, Any?>(
                    "barCode" to sku.barcode,
                    "enable" to 1,
                    "skuProperties" to skuProps
                )
                // 商家SKU编码使用条码
                if (sku.barcode.isNotBlank()) {
                    skuEntry["merchantSkuCode"] = sku.barcode
                }
                skuEntry.putAll(skuPriceMap)
                skuBody += skuEntry
                a.skuResults.add(
                    SkuResult(
                        barcode = sku.barcode, color = color, size = sku.size,
                        ok = true, error = groupWarns.lastOrNull()
                    )
                )
                a.skuCount++
            }

            // propertyPic
            val propertyPic = if (colorProp != null) {
                mapOf(
                    "propertyCode" to colorProp.propertyCode,
                    "propertyValue" to color,
                    "pics" to picIds.mapIndexed { i, fid -> mapOf("resourceId" to fid, "position" to (i + 1)) }
                )
            } else {
                mapOf<String, Any?>(
                    "pics" to picIds.mapIndexed { i, fid -> mapOf("resourceId" to fid, "position" to (i + 1)) }
                )
            }

            groupBody += mapOf(
                "merchantMainPropertyNo" to finalColorNo,
                "propertyPic" to propertyPic,
                "skuList" to skuBody
            )
            a.groupResults.add(
                GroupResult(
                    color = color,
                    merchantMainPropertyNo = finalColorNo,
                    propertyPicCount = picIds.size,
                    skuCount = groupSkus.size,
                    warnings = groupWarns.distinct()
                )
            )
        }

        // 销售属性定义
        val salesPropList = mutableListOf<Map<String, Any?>>()
        colorProp?.let {
            salesPropList += mapOf(
                "propertyCode" to it.propertyCode,
                "propertyName" to it.propertyName,
                "priority" to 1,
                "propertyValueList" to distinctColors.mapIndexed { i, v -> mapOf("value" to v, "orderNum" to (i + 1)) }
            )
        }
        sizeProp?.let {
            salesPropList += mapOf(
                "propertyCode" to it.propertyCode,
                "propertyName" to it.propertyName,
                "priority" to 2,
                "propertyValueList" to distinctSizes.mapIndexed { i, v -> mapOf("value" to v, "orderNum" to (i + 1)) }
            )
        }
        if (colorProp == null || sizeProp == null) {
            a.warnings.add("未能从类目属性解析出颜色/尺码销售属性 propertyCode，skuProperties 将留空")
        }

        // ===== 基本属性 propertyList：材质 + 季节 + 性别 + 单位 + 原产国 + 其它 overrides =====
        data class BasicProp(val code: String, val name: String, val required: Boolean)
        val basicProps: List<BasicProp> = try {
            categorySchema.filter { it.get("propertyType")?.asText() == "0" }.map { p ->
                BasicProp(
                    code = p.get("propertyCode")?.asText() ?: "",
                    name = p.get("propertyName")?.asText() ?: "",
                    required = p.get("required")?.asBoolean() ?: false
                )
            }
        } catch (e: Exception) {
            a.warnings.add("解析类目基本属性失败：${e.message}")
            emptyList()
        }
        fun basicCode(keywords: List<String>, fallback: String): String =
            basicProps.firstOrNull { bp -> keywords.any { bp.name.contains(it) } }?.code?.ifBlank { fallback }
                ?: fallback

        val materialCode = basicCode(listOf("材质", "成分"), "P1003")
        val seasonCode = basicCode(listOf("季节"), "P1004")
        val genderCode = basicCode(listOf("性别"), "P1005")
        val unitCode = basicCode(listOf("单位"), "P1026")
        val originCode = basicCode(listOf("原产国", "产地"), "P1006")

        val overrideBasic = (overrides?.basicProperties ?: emptyList()).associateBy { it.code }
        val propList = mutableListOf<Map<String, Any?>>()
        fun addProp(code: String, value: String?) {
            val v = value?.trim().orEmpty()
            if (code.isNotBlank() && v.isNotEmpty()) {
                propList += mapOf(
                    "propertyCode" to code,
                    "propertyValues" to listOf(mapOf("propertyValue" to v, "priority" to 1))
                )
            }
        }

        // 材质（overrides.material 必填，1~30 字）
        val materialVal = overrides?.material?.trim().orEmpty()
        if (materialVal.isEmpty()) {
            a.errors.add("缺少材质(material)：请在发布参数 overrides.material 中填写")
        } else if (materialVal.length > 30) {
            a.errors.add("材质(material)超过30字（当前 ${materialVal.length} 字）")
        } else {
            addProp(materialCode, materialVal)
        }
        // 季节：overrides.basicProperties 优先，否则 product.seasons，需映射到爱库存预定义值
        val seasonRawValue = overrideBasic[seasonCode]?.value ?: product.seasons
        val seasonMappedValue = if (seasonRawValue.isNotBlank()) {
            // 从已获取的类目属性 schema 中获取季节的预定义值列表
            val seasonNode = categorySchema.firstOrNull { 
                it.get("propertyCode")?.asText() == seasonCode 
            }
            val allowedValues = mutableListOf<String>()
            seasonNode?.get("propertyValues")?.forEach { pv ->
                (pv.get("propertyValue")?.asText() ?: pv.get("value")?.asText())
                    ?.takeIf { it.isNotBlank() }?.let { allowedValues.add(it) }
            }
            
            if (allowedValues.isNotEmpty()) {
                // 映射逻辑：从 product.seasons 中提取季节关键词
                val seasonKeywords = listOf("春" to listOf("春季", "春"), "夏" to listOf("夏季", "夏"), 
                                          "秋" to listOf("秋季", "秋"), "冬" to listOf("冬季", "冬"))
                val matchedKeyword = seasonKeywords.firstOrNull { (keyword, _) -> 
                    seasonRawValue.contains(keyword) 
                }
                if (matchedKeyword != null) {
                    // 优先匹配完整词（如"春季"），否则匹配单字（如"春"）
                    val matched = allowedValues.firstOrNull { allowed -> 
                        matchedKeyword.second.any { allowed.contains(it) }
                    }
                    if (matched != null) {
                        log.debug("季节值映射: '{}' -> '{}'", seasonRawValue, matched)
                        matched
                    } else {
                        log.warn("季节值 '{}' 无法映射到爱库存预定义值 {}，使用原值", seasonRawValue, allowedValues)
                        seasonRawValue
                    }
                } else {
                    log.warn("季节值 '{}' 未包含季节关键词(春夏秋冬)，使用原值", seasonRawValue)
                    seasonRawValue
                }
            } else {
                log.warn("未找到季节属性 P1004 的预定义值列表，使用原值 '{}'", seasonRawValue)
                seasonRawValue
            }
        } else ""
        addProp(seasonCode, seasonMappedValue)
        // 性别/单位/原产国：overrides.basicProperties 优先，否则配置默认
        addProp(genderCode, overrideBasic[genderCode]?.value ?: cfg.defaultGender())
        addProp(unitCode, overrideBasic[unitCode]?.value ?: cfg.defaultUnit())
        addProp(originCode, overrideBasic[originCode]?.value ?: cfg.defaultOriginCountry())
        // 其它 overrides.basicProperties 中非空且未覆盖项
        val coveredCodes = setOf(materialCode, seasonCode, genderCode, unitCode, originCode)
        overrideBasic.forEach { (code, bp) ->
            if (code !in coveredCodes && bp.value?.isNotBlank() == true) addProp(code, bp.value)
        }
        // 类目必填基本属性仍无值 -> errors
        basicProps.filter { it.required }.forEach { bp ->
            val has = propList.any { it["propertyCode"] == bp.code }
            if (!has) a.errors.add("类目必填基本属性[${bp.name}(${bp.code})]未提供值")
        }

        if (upload) {
            a.body += mapOf(
                "brandId" to (a.brandId.toIntOrNull() ?: a.brandId),
                "categoryCode" to a.categoryCode,
                "productTypeCode" to a.productTypeCode,
                "merStyleNo" to osn,
                "productName" to product.name,
                "operator" to operator,
                "sevenDayReturnGoods" to (overrides?.sevenDayReturn ?: cfg.sevenDayReturn()),
                "isExchangeGoods" to (overrides?.exchangeGoods ?: cfg.exchangeGoods()),
                "mainImageList" to topMainIds.mapIndexed { i, fid -> mapOf("resourceId" to fid, "position" to (i + 1)) },
                "detailImageList" to detailIds.mapIndexed { i, fid -> mapOf("resourceId" to fid, "position" to (i + 1)) },
                "productSalesPropertyList" to salesPropList,
                "productGroupList" to groupBody,
                "propertyList" to propList
            )
            overrides?.shopCode?.takeIf { it.isNotBlank() }?.let { a.body["shopCode"] = it }
                ?: cfg.shopCode().takeIf { it.isNotBlank() }?.let { a.body["shopCode"] = it }
            swingTagId?.let { a.body["swingTagImage"] = mapOf("resourceId" to it) }
            sizeImageResId?.let { a.body["sizeImage"] = mapOf("resourceId" to it) }
        } else {
            // preflight 也把 propertyList 摘要放进 warnings 供前端核对
            if (propList.isEmpty()) a.warnings.add("propertyList 为空")
        }

        return a
    }

    /** 价格换算：supply≤low≤crossed，不满足就近修正 */
    private fun calcPrices(sku: ProductSkuEntity, p: PriceOverrides?): Triple<BigDecimal, BigDecimal, BigDecimal?> {
        val sale = sku.salePrice
        val supply = sale.multiply(BigDecimal("0.82")).setScale(2, RoundingMode.HALF_UP)
        val crossed = sku.marketPrice.setScale(2, RoundingMode.HALF_UP)
        return Triple(supply, crossed, null)
    }

    private fun checkValueAllowed(
        propName: String,
        value: String,
        allowCustom: Boolean,
        allowed: Set<String>
    ): String? {
        if (allowCustom || allowed.isEmpty()) return null
        if (value !in allowed) return "属性[$propName]值[$value]不在候选值内且不允许自定义"
        return null
    }

    /**
     * 色号 = 货号去掉款号前缀（如 XA3405027205 -> 205）。
     * 货号不以款号开头时返回 null，由调用方兜底为颜色名。
     */
    private fun colorNoOf(msn: String, osn: String): String? {
        val value = msn.trim()
        if (value.isEmpty() || osn.isBlank() || !value.startsWith(osn)) return null
        return value.removePrefix(osn).trim().trimStart('-', '_', '/', ' ').ifBlank { null }
    }

    /**
     * 图片归属货号：img.msn 非空用它；否则解析原始 key（按 / 或 \ 切段，定位 osn 段，
     * 其后 ≥2 段则第 1 段为货号/色号，否则款级 null）。
     */
    private fun effectiveMsn(img: ProductImageEntity, osn: String): String? {
        img.msn?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val parts = img.url.replace('\\', '/').split('/').filter { it.isNotEmpty() }
        val idx = parts.indexOf(osn)
        if (idx >= 0 && idx + 1 < parts.size) {
            val after = parts.drop(idx + 1)
            if (after.size >= 2) return after[0]
        }
        return null
    }

    private fun saveRecord(
        a: Assembly,
        status: String,
        itemCode: String?,
        response: String?,
        error: String?
    ): AikucunPublishRecordEntity {
        val now = LocalDateTime.now()
        val rec = AikucunPublishRecordEntity(
            productId = a.product.id,
            osn = a.product.osn,
            productName = a.product.name,
            brandId = a.brandId,
            categoryCode = a.categoryCode,
            productTypeCode = a.productTypeCode,
            itemCode = itemCode,
            status = status,
            channelEnv = cfg.env(),
            imageCount = a.imageCount,
            skuCount = a.skuCount,
            requestJson = if (a.body.isEmpty()) null else objectMapper.writeValueAsString(a.body),
            responseJson = response,
            errorMessage = error,
            createdBy = a.operator,
            createTime = now,
            updateTime = now
        )
        publishRecordMapper.insert(rec)
        return rec
    }

    private fun Assembly.toResult(
        success: Boolean,
        status: String,
        itemCode: String?,
        recordId: Long?,
        message: String? = null
    ): PublishResult = PublishResult(
        success = success,
        productId = product.id ?: 0,
        osn = product.osn,
        itemCode = itemCode,
        recordId = recordId,
        status = status,
        env = cfg.env(),
        productName = product.name,
        groupCount = groupResults.size,
        imageCount = imageResults.size,
        skuCount = skuResults.size,
        imageResults = imageResults,
        skuResults = skuResults,
        groupResults = groupResults,
        warnings = warnings.distinct(),
        errors = errors,
        message = message,
        forbiddenCheck = forbiddenCheck
    )
}
