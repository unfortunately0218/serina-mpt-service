package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.product.dao.ProductMapper
import com.soofashion.mpts.module.product.dao.ProductQualificationFabricMapper
import com.soofashion.mpts.module.product.dao.ProductQualificationLabelMapper
import com.soofashion.mpts.module.product.dao.ProductQualificationMapper
import com.soofashion.mpts.module.product.dao.ProductQualificationReportMapper
import com.soofashion.mpts.module.product.dao.ProductSkuMapper
import com.soofashion.mpts.module.product.dto.FabricRequiredBatchDTO
import com.soofashion.mpts.module.product.dto.QualificationDeleteBatchDTO
import com.soofashion.mpts.module.product.dto.QualificationFabricBatchDTO
import com.soofashion.mpts.module.product.dto.QualificationFileSaveDTO
import com.soofashion.mpts.module.product.dto.QualificationReportBindDTO
import com.soofashion.mpts.module.product.dto.QualificationReportMetaDTO
import com.soofashion.mpts.module.product.dto.QualificationReportSaveDTO
import com.soofashion.mpts.module.product.entity.ProductEntity
import com.soofashion.mpts.module.product.entity.ProductImageEntity.ImageType
import com.soofashion.mpts.module.product.entity.ProductQualificationEntity
import com.soofashion.mpts.module.product.entity.ProductQualificationFabricEntity
import com.soofashion.mpts.module.product.entity.ProductQualificationLabelEntity
import com.soofashion.mpts.module.product.entity.ProductQualificationReportEntity
import com.soofashion.mpts.module.product.entity.ProductSkuEntity
import com.soofashion.mpts.module.product.vo.QualificationDetailVO
import com.soofashion.mpts.module.product.vo.QualificationFileVO
import com.soofashion.mpts.module.product.vo.QualificationListItemVO
import com.soofashion.mpts.module.product.vo.QualificationReportLibraryVO
import com.soofashion.mpts.module.product.vo.QualificationReportVO
import com.soofashion.mpts.module.product.vo.QualificationScopeVO
import com.soofashion.mpts.module.storage.service.FileStorageService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.io.InputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * 商品资质：质检报告（按颜色 + 部位）、标签图、面料成分证明材料
 *
 * - 颜色/部位在数据对象中为数组，空数组表示「全部」；落库为原文本列的 JSON 数组；
 * - 面料成分证明需求记录在 product_qualification（款级），无记录视为不需要；
 * - 文件在库中只存存储 key，读取时统一解析为可访问 URL。
 */
@Service
class ProductQualificationService(
    private val productMapper: ProductMapper,
    private val productSkuMapper: ProductSkuMapper,
    private val qualificationMapper: ProductQualificationMapper,
    private val reportMapper: ProductQualificationReportMapper,
    private val labelMapper: ProductQualificationLabelMapper,
    private val fabricMapper: ProductQualificationFabricMapper,
    private val productImageService: ProductImageService,
    private val fileStorageService: FileStorageService,
    private val productImageThumbnailService: ProductImageThumbnailService,
    private val reportNoDetector: ReportNoDetector
) {

    /**
     * 资质列表：商品 + 报告/标签/证明汇总，可按款号、品类、品牌、面料证明需求/上传情况筛选
     */
    fun page(
        pageNum: Long,
        pageSize: Long,
        name: String? = null,
        osn: List<String>? = null,
        category: List<String>? = null,
        brandSn: List<String>? = null,
        fabricRequired: Boolean? = null,
        fabricUploaded: Boolean? = null
    ): Page<QualificationListItemVO> {
        val wrapper = QueryWrapper<ProductEntity>()
        val osnKeywords = normalize(osn)
        val categories = normalize(category)
        val brandSns = normalize(brandSn)
        wrapper
            .like(!name.isNullOrBlank(), "name", name?.trim())
            .`in`(categories.isNotEmpty(), "category", categories)
            .`in`(brandSns.isNotEmpty(), "brand_sn", brandSns)

        // 默认仅展示已进入资质流程的款；按款号搜索时放开限制，保证尚未上传资质的款也能搜到并补录
        if (osnKeywords.isEmpty()) {
            wrapper.apply(
                """
                EXISTS (SELECT 1 FROM product_qualification_report r WHERE r.osn = product.osn)
                OR EXISTS (SELECT 1 FROM product_qualification_label l WHERE l.osn = product.osn)
                OR EXISTS (SELECT 1 FROM product_qualification_fabric f WHERE f.osn = product.osn)
                OR EXISTS (SELECT 1 FROM product_qualification q WHERE q.osn = product.osn)
                """.trimIndent()
            )
        }

        if (fabricRequired != null) {
            val exists = """
                EXISTS (SELECT 1 FROM product_qualification q
                        WHERE q.osn = product.osn AND q.fabric_proof_required = 1)
            """.trimIndent()
            wrapper.apply(if (fabricRequired) exists else "NOT $exists")
        }
        if (fabricUploaded != null) {
            val exists = """
                EXISTS (SELECT 1 FROM product_qualification_fabric f WHERE f.osn = product.osn)
            """.trimIndent()
            wrapper.apply(if (fabricUploaded) exists else "NOT $exists")
        }
        if (osnKeywords.isNotEmpty()) {
            // 款号、主货号、款内 SKU 货号命中均视为匹配
            wrapper.and { nested ->
                osnKeywords.forEachIndexed { index, keyword ->
                    if (index > 0) nested.or()
                    nested.apply(
                        "(osn LIKE {0} OR msn LIKE {0}" +
                            " OR EXISTS (SELECT 1 FROM product_sku ps WHERE ps.osn = product.osn AND ps.msn LIKE {0}))",
                        "%$keyword%"
                    )
                }
            }
        }
        wrapper.orderByDesc("id")

        val result = productMapper.selectPage(Page(pageNum, pageSize), wrapper)
        val osns = result.records.map { it.osn }.filter { it.isNotBlank() }

        val requiredMap = if (osns.isEmpty()) emptyMap() else qualificationMapper.selectList(
            QueryWrapper<ProductQualificationEntity>().`in`("osn", osns)
        ).associate { it.osn to (it.fabricProofRequired == 1) }

        val reportRows = if (osns.isEmpty()) emptyList() else reportMapper.selectList(
            QueryWrapper<ProductQualificationReportEntity>().`in`("osn", osns).orderByAsc("id")
        )
        val reportsByOsn = reportRows.groupBy { it.osn }
        val scopesByOsn = reportsByOsn.mapValues { (_, rows) ->
            rows.map { QualificationScopeVO(it.colors, it.parts) }.distinct()
        }
        val reportFiles = displayFiles(
            reportRows.map { DisplayFile(it.storageKey, it.fileName, it.contentType) }
        )
        val reportVOByOsn = reportRows.mapIndexed { index, entity ->
            entity.osn to entity.toVO(reportFiles[index].url, reportFiles[index].thumbUrl)
        }.groupBy({ it.first }, { it.second })

        val labelRows = if (osns.isEmpty()) emptyList() else labelMapper.selectList(
            QueryWrapper<ProductQualificationLabelEntity>()
                .`in`("osn", osns)
                .orderByAsc("position", "id")
        )
        val labelFiles = displayFiles(
            labelRows.map { DisplayFile(it.storageKey, it.fileName, it.contentType) }
        )
        val manualLabelsByOsn = labelRows.mapIndexed { index, entity ->
            entity.osn to entity.toVO(labelFiles[index].url, labelFiles[index].thumbUrl)
        }.groupBy({ it.first }, { it.second })
        val autoLabelsByOsn = autoLabelFiles(
            osns.filter { manualLabelsByOsn[it].isNullOrEmpty() }
        )

        val fabricRows = if (osns.isEmpty()) emptyList() else fabricMapper.selectList(
            QueryWrapper<ProductQualificationFabricEntity>().`in`("osn", osns).orderByAsc("id")
        )
        val fabricFiles = displayFiles(
            fabricRows.map { DisplayFile(it.storageKey, it.fileName, it.contentType) }
        )
        val fabricByOsn = fabricRows.mapIndexed { index, entity ->
            entity.osn to entity.toVO(fabricFiles[index].url, fabricFiles[index].thumbUrl)
        }.groupBy({ it.first }, { it.second })

        val covers = productImageService.listCoverByOsns(osns)
        val coverThumbs = if (covers.isEmpty()) emptyList() else fileStorageService.thumbnailUrls(
            covers.map { it.url }, PRODUCT_THUMB_WIDTH, PRODUCT_THUMB_HEIGHT
        )
        val coverUrls = if (covers.isEmpty()) emptyList() else
            fileStorageService.resolveUrls(covers.map { it.url })
        val productThumbByOsn = covers.mapIndexed { index, image ->
            image.osn to coverThumbs[index]
        }.toMap()
        val productImageByOsn = covers.mapIndexed { index, image ->
            image.osn to coverUrls[index]
        }.toMap()

        val vos = result.records.map { product ->
            val manualLabels = manualLabelsByOsn[product.osn].orEmpty()
            val labels = manualLabels.ifEmpty { autoLabelsByOsn[product.osn].orEmpty() }
            QualificationListItemVO(
                product = product,
                productThumb = productThumbByOsn[product.osn].orEmpty(),
                productImage = productImageByOsn[product.osn].orEmpty(),
                reportCount = reportsByOsn[product.osn]?.size ?: 0,
                labelCount = labels.size,
                reportScopes = scopesByOsn[product.osn].orEmpty(),
                reports = reportVOByOsn[product.osn].orEmpty(),
                labels = labels,
                labelAuto = manualLabels.isEmpty() && labels.isNotEmpty(),
                fabricProofRequired = requiredMap[product.osn] == true,
                fabricFileCount = fabricByOsn[product.osn]?.size ?: 0,
                fabricFiles = fabricByOsn[product.osn].orEmpty()
            )
        }
        val voPage = Page<QualificationListItemVO>(pageNum, pageSize, result.total)
        voPage.records = vos
        return voPage
    }

    /**
     * 款级资质详情
     */
    fun detail(osn: String): QualificationDetailVO {
        val key = osn.trim()
        val product = productMapper.selectOne(
            QueryWrapper<ProductEntity>().eq("osn", key).last("LIMIT 1")
        ) ?: throw IllegalArgumentException("商品不存在：$key")

        val colors = productSkuMapper.selectList(
            QueryWrapper<ProductSkuEntity>().select("color").eq("osn", key)
        ).map { it.color }.filter { it.isNotBlank() }.distinct()

        val reportRows = reportMapper.selectList(
            QueryWrapper<ProductQualificationReportEntity>().eq("osn", key).orderByAsc("id")
        )
        val labelRows = labelMapper.selectList(
            QueryWrapper<ProductQualificationLabelEntity>().eq("osn", key).orderByAsc("position", "id")
        )
        val fabricRows = fabricMapper.selectList(
            QueryWrapper<ProductQualificationFabricEntity>().eq("osn", key).orderByAsc("id")
        )

        val reportFiles = displayFiles(
            reportRows.map { DisplayFile(it.storageKey, it.fileName, it.contentType) }
        )
        val labelFiles = displayFiles(
            labelRows.map { DisplayFile(it.storageKey, it.fileName, it.contentType) }
        )
        val fabricFiles = displayFiles(
            fabricRows.map { DisplayFile(it.storageKey, it.fileName, it.contentType) }
        )

        val usedParts = reportRows.flatMap { it.parts }.map { it.trim() }.filter { it.isNotEmpty() }
        val partOptions = (PART_PRESETS + usedParts).distinct()
        val usedMaterials = reportRows.map { it.material.trim() }.filter { it.isNotEmpty() }
        val materialOptions = (MATERIAL_PRESETS + usedMaterials).distinct()

        return QualificationDetailVO(
            product = product,
            osn = key,
            colors = colors,
            partOptions = partOptions,
            materialOptions = materialOptions,
            fabricProofRequired = qualificationMapper.selectById(key)?.fabricProofRequired == 1,
            reports = reportRows.mapIndexed { index, entity ->
                entity.toVO(reportFiles[index].url, reportFiles[index].thumbUrl)
            },
            labels = labelRows.mapIndexed { index, entity ->
                entity.toVO(labelFiles[index].url, labelFiles[index].thumbUrl)
            }.ifEmpty { autoLabelFiles(listOf(key))[key].orEmpty() },
            fabricFiles = fabricRows.mapIndexed { index, entity ->
                entity.toVO(fabricFiles[index].url, fabricFiles[index].thumbUrl)
            }
        )
    }

    // ====================== 质检报告 ======================

    /**
     * 上传并归属质检报告：同一份文件占一行，颜色/部位以数组保存。
     */
    @Transactional
    fun addReports(request: QualificationReportSaveDTO, creator: String): Int {
        val osn = requireOsn(request.osn)
        requireProduct(osn)
        val colors = scopeValues(request.colors)
        val parts = scopeValues(request.parts)
        val material = request.material.trim()
        val reportNo = request.reportNo.trim()
        val files = request.files.filter { !it.storageKey.isNullOrBlank() }

        if (files.isEmpty()) {
            // 文件非必传：同范围已有占位时不重复落库，列表据此展示「报告缺失」
            val duplicated = reportMapper.selectList(
                QueryWrapper<ProductQualificationReportEntity>()
                    .eq("osn", osn)
                    .eq("storage_key", "")
            ).any { it.colors == colors && it.parts == parts }
            if (duplicated) return 0
            reportMapper.insert(
                ProductQualificationReportEntity(
                    osn = osn,
                    colors = colors,
                    parts = parts,
                    material = material,
                    reportNo = reportNo,
                    storageKey = "",
                    createTime = LocalDateTime.now(),
                    creator = creator
                )
            )
            return 1
        }

        deletePlaceholders(osn, colors, parts)
        val detectedNumbers = mutableMapOf<String, String>()
        var changed = 0
        files.forEach { file ->
            val storageKey = fileStorageService.normalizeKey(file.storageKey!!)
            val fileReportNo = reportNo.ifBlank {
                detectReportNoCached(storageKey, file.fileName, detectedNumbers)
            }
            val affected = upsertReport(
                osn = osn,
                storageKey = storageKey,
                colors = colors,
                parts = parts,
                material = material,
                reportNo = fileReportNo,
                fileName = file.fileName.orEmpty(),
                fileSize = file.fileSize,
                contentType = file.contentType.orEmpty(),
                creator = creator
            )
            if (affected) changed++
        }
        return changed
    }

    /** 报告编号自动检测（上传后前端可立即预填） */
    fun detectReportNo(storageKey: String, fileName: String?): String =
        reportNoDetector.detect(storageKey, fileName)

    /**
     * 从商品列表选取款号加入资质流程。
     *
     * 落一条 fabric_proof_required=0 的款级记录即可让列表可见；
     * 已存在的款不覆盖原证明需求。
     */
    @Transactional
    fun joinFlow(osns: List<String>, creator: String): Int {
        val keys = osns.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (keys.isEmpty()) throw IllegalArgumentException("请至少选择一个款")
        ensureProductsExist(keys)
        val existing = qualificationMapper.selectList(
            QueryWrapper<ProductQualificationEntity>().`in`("osn", keys)
        ).map { it.osn }.toSet()
        var joined = 0
        keys.filterNot { it in existing }.forEach { osn ->
            qualificationMapper.insert(
                ProductQualificationEntity(
                    osn = osn,
                    fabricProofRequired = 0,
                    updateTime = LocalDateTime.now(),
                    creator = creator
                )
            )
            joined++
        }
        return joined
    }

    /**
     * 绑定已上传的报告到指定款（颜色/部位多选，同一份文件只占一行）
     */
    @Transactional
    fun bindReports(request: QualificationReportBindDTO, creator: String): Int {
        val osn = requireOsn(request.osn)
        requireProduct(osn)
        val colors = scopeValues(request.colors)
        val parts = scopeValues(request.parts)
        val storageKeys = request.storageKeys
            .map { fileStorageService.normalizeKey(it) }
            .filter { it.isNotBlank() }
            .distinct()
        if (storageKeys.isEmpty()) throw IllegalArgumentException("请选择要绑定的质检报告")

        // 报告库按存储 key 去重，取该文件最近一条记录作为元数据来源
        val sources = reportMapper.selectList(
            QueryWrapper<ProductQualificationReportEntity>()
                .`in`("storage_key", storageKeys)
                .orderByDesc("id")
        ).groupBy { it.storageKey }.mapValues { it.value.first() }
        if (sources.isEmpty()) throw IllegalArgumentException("所选质检报告不存在")

        deletePlaceholders(osn, colors, parts)
        val detectedNumbers = mutableMapOf<String, String>()
        var changed = 0
        storageKeys.forEach { storageKey ->
            val source = sources[storageKey] ?: return@forEach
            val sourceReportNo = source.reportNo.ifBlank {
                detectReportNoCached(storageKey, source.fileName, detectedNumbers)
            }
            val affected = upsertReport(
                osn = osn,
                storageKey = storageKey,
                colors = colors,
                parts = parts,
                material = source.material,
                reportNo = sourceReportNo,
                fileName = source.fileName,
                fileSize = source.fileSize,
                contentType = source.contentType,
                creator = creator
            )
            if (affected) changed++
        }
        return changed
    }

    /** 编辑报告库条目；同一存储文件被多款/颜色/部位引用时统一更新 */
    @Transactional
    fun updateReportLibrary(storageKey: String, fileName: String, material: String, reportNo: String): Boolean {
        val key = storageKey.trim()
        if (key.isEmpty()) throw IllegalArgumentException("质检报告不存在")
        var name = fileName.trim()
        if (name.isEmpty()) throw IllegalArgumentException("报告名称不能为空")
        if (name.length > 255) throw IllegalArgumentException("报告名称不能超过 255 个字符")
        // 保持扩展名，避免改名后预览/导出丢失文件类型
        val ext = key.substringAfterLast('.', "").takeIf { it.isNotEmpty() }
        if (ext != null && !name.endsWith(".$ext", ignoreCase = true)) name = "$name.$ext"
        return reportMapper.update(
            null,
            UpdateWrapper<ProductQualificationReportEntity>()
                .eq("storage_key", key)
                .set("file_name", name)
                .set("material", material.trim().take(255))
                .set("report_no", reportNo.trim().take(128))
        ) > 0
    }

    /** 编辑报告绑定：颜色/部位多选，材质/编号/文件同步到该行 */
    @Transactional
    fun updateReportMeta(id: Long, request: QualificationReportMetaDTO): Boolean {
        val entity = reportMapper.selectById(id)
            ?: throw IllegalArgumentException("质检报告不存在：$id")
        val colors = scopeValues(if (request.colors.isEmpty()) listOf(request.color) else request.colors)
            .map { it.take(64) }.distinct()
        val parts = scopeValues(if (request.parts.isEmpty()) listOf(request.part) else request.parts)
            .map { it.take(64) }.distinct()
        val material = request.material.trim().take(255)
        val reportNo = request.reportNo.trim().take(128)
        val file = request.file?.takeIf { !it.storageKey.isNullOrBlank() }
        val newKey = file?.let { fileStorageService.normalizeKey(it.storageKey!!) }
            ?: entity.storageKey

        // 换成另一行已绑定的报告：范围合并到目标行，当前行删除
        val target = if (newKey.isNotBlank() && newKey != entity.storageKey) {
            findReportRow(entity.osn, newKey)?.takeIf { it.id != entity.id }
        } else null

        if (target != null) {
            reportMapper.updateById(
                target.copy(
                    colors = mergeScope(target.colors, colors),
                    parts = mergeScope(target.parts, parts),
                    material = material.ifBlank { target.material },
                    reportNo = reportNo.ifBlank { target.reportNo }
                )
            )
            reportMapper.deleteById(entity.id)
        } else {
            reportMapper.updateById(
                entity.copy(
                    colors = colors,
                    parts = parts,
                    material = material,
                    reportNo = reportNo,
                    storageKey = newKey,
                    fileName = file?.fileName ?: entity.fileName,
                    fileSize = file?.fileSize ?: entity.fileSize,
                    contentType = file?.contentType ?: entity.contentType
                )
            )
        }
        deletePlaceholders(entity.osn, colors, parts)
        if (file != null && newKey != entity.storageKey) deleteFileIfUnused(entity.storageKey)
        return true
    }

    @Transactional
    fun deleteReport(id: Long): Boolean {
        val entity = reportMapper.selectById(id)
            ?: throw IllegalArgumentException("质检报告不存在：$id")
        val removed = reportMapper.deleteById(id) > 0
        if (removed) deleteFileIfUnused(entity.storageKey)
        return removed
    }

    /** 下载单条报告文件，文件名按「款号-报告编号」重命名 */
    fun openReportFile(id: Long): QualificationReportDownloadFile {
        val entity = reportMapper.selectById(id)
            ?: throw IllegalArgumentException("质检报告不存在：$id")
        val key = entity.storageKey.trim()
        if (key.isEmpty()) throw IllegalArgumentException("该报告未上传文件")
        val ext = entity.fileName.substringAfterLast('.', "")
            .ifBlank { key.substringAfterLast('.', "") }
        val base = listOf(entity.osn.trim(), entity.reportNo.trim())
            .filter { it.isNotEmpty() }
            .joinToString("-")
            .ifEmpty { entity.fileName.substringBeforeLast('.', "质检报告") }
        return QualificationReportDownloadFile(
            fileName = if (ext.isBlank()) base else "$base.$ext",
            contentType = entity.contentType.ifBlank { downloadContentType(ext) },
            size = entity.fileSize,
            stream = fileStorageService.open(key)
        )
    }

    private fun downloadContentType(ext: String): String = when (ext.lowercase()) {
        "pdf" -> "application/pdf"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        else -> "application/octet-stream"
    }

    /**
     * 已上传报告库：按存储 key 去重，可绑定到多个款
     */
    fun reportLibrary(keyword: String? = null, limit: Int = 200): List<QualificationReportLibraryVO> {
        val rows = reportMapper.selectMaps(
            QueryWrapper<ProductQualificationReportEntity>()
                .select(
                    "storage_key",
                    "MAX(file_name) AS file_name",
                    "MAX(material) AS material",
                    "MAX(report_no) AS report_no",
                    "MAX(file_size) AS file_size",
                    "MAX(content_type) AS content_type",
                    "COUNT(*) AS usage_count",
                    "MAX(create_time) AS last_used_time"
                )
                .ne("storage_key", "")
                .like(!keyword.isNullOrBlank(), "file_name", keyword?.trim())
                .groupBy("storage_key")
                .orderByDesc("last_used_time")
                .last("LIMIT ${limit.coerceIn(1, 500)}")
        )
        val displayUrls = fileStorageService.resolveUrls(
            rows.map { row -> row["storage_key"]?.toString().orEmpty() }
        )
        return rows.mapIndexed { index, row ->
            QualificationReportLibraryVO(
                storageKey = row["storage_key"]?.toString().orEmpty(),
                fileName = row["file_name"]?.toString().orEmpty(),
                material = row["material"]?.toString().orEmpty(),
                reportNo = row["report_no"]?.toString().orEmpty(),
                fileSize = (row["file_size"] as? Number)?.toLong() ?: 0,
                contentType = row["content_type"]?.toString().orEmpty(),
                url = displayUrls[index],
                usageCount = (row["usage_count"] as? Number)?.toInt() ?: 0,
                lastUsedTime = formatTime(row["last_used_time"])
            )
        }
    }

    // ====================== 标签图 / 面料证明 ======================

    @Transactional
    fun addLabels(request: QualificationFileSaveDTO, creator: String): Int {
        val osn = requireOsn(request.osn)
        requireProduct(osn)
        val files = request.files.filter { !it.storageKey.isNullOrBlank() }
        if (files.isEmpty()) throw IllegalArgumentException("请至少上传一张标签图")

        var position = labelMapper.selectList(
            QueryWrapper<ProductQualificationLabelEntity>()
                .select("position")
                .eq("osn", osn)
                .orderByDesc("position")
                .last("LIMIT 1")
        ).firstOrNull()?.position ?: 0
        var inserted = 0
        files.forEach { file ->
            position++
            labelMapper.insert(
                ProductQualificationLabelEntity(
                    osn = osn,
                    storageKey = fileStorageService.normalizeKey(file.storageKey!!),
                    fileName = file.fileName.orEmpty(),
                    fileSize = file.fileSize,
                    contentType = file.contentType.orEmpty(),
                    position = position,
                    createTime = LocalDateTime.now(),
                    creator = creator
                )
            )
            inserted++
        }
        return inserted
    }

    @Transactional
    fun deleteLabel(id: Long): Boolean {
        val entity = labelMapper.selectById(id)
            ?: throw IllegalArgumentException("标签图不存在：$id")
        val removed = labelMapper.deleteById(id) > 0
        if (removed) deleteFileIfUnused(entity.storageKey)
        return removed
    }

    @Transactional
    fun addFabricFiles(request: QualificationFileSaveDTO, creator: String): Int {
        val osn = requireOsn(request.osn)
        requireProduct(osn)
        val files = request.files.filter { !it.storageKey.isNullOrBlank() }
        if (files.isEmpty()) throw IllegalArgumentException("请至少上传一份面料成分证明材料")

        files.forEach { file ->
            fabricMapper.insert(
                ProductQualificationFabricEntity(
                    osn = osn,
                    storageKey = fileStorageService.normalizeKey(file.storageKey!!),
                    fileName = file.fileName.orEmpty(),
                    fileSize = file.fileSize,
                    contentType = file.contentType.orEmpty(),
                    createTime = LocalDateTime.now(),
                    creator = creator
                )
            )
        }
        return files.size
    }

    @Transactional
    fun deleteFabricFile(id: Long): Boolean {
        val entity = fabricMapper.selectById(id)
            ?: throw IllegalArgumentException("面料成分证明材料不存在：$id")
        val removed = fabricMapper.deleteById(id) > 0
        if (removed) deleteFileIfUnused(entity.storageKey)
        return removed
    }

    /**
     * 批量修改面料成分证明文件：可同时应用到多个款，overwrite 时先清空已有证明。
     */
    @Transactional
    fun batchFabricFiles(request: QualificationFabricBatchDTO, creator: String): Int {
        val osns = request.osns.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (osns.isEmpty()) throw IllegalArgumentException("请至少选择一个款")
        ensureProductsExist(osns)
        val files = request.files.filter { !it.storageKey.isNullOrBlank() }
        if (files.isEmpty()) throw IllegalArgumentException("请至少上传一份面料成分证明材料")

        val removedKeys = if (request.overwrite) {
            val existing = fabricMapper.selectList(
                QueryWrapper<ProductQualificationFabricEntity>().`in`("osn", osns)
            )
            fabricMapper.delete(QueryWrapper<ProductQualificationFabricEntity>().`in`("osn", osns))
            existing.map { it.storageKey }.distinct()
        } else {
            emptyList()
        }

        files.forEach { file ->
            val key = fileStorageService.normalizeKey(file.storageKey!!)
            osns.forEach { osn ->
                fabricMapper.insert(
                    ProductQualificationFabricEntity(
                        osn = osn,
                        storageKey = key,
                        fileName = file.fileName.orEmpty(),
                        fileSize = file.fileSize,
                        contentType = file.contentType.orEmpty(),
                        createTime = LocalDateTime.now(),
                        creator = creator
                    )
                )
            }
        }

        // 先落新引用再清理旧文件，避免同一内容被新记录复用时误删
        removedKeys.forEach { deleteFileIfUnused(it) }
        return osns.size
    }

    /**
     * 删除整款资质：质检报告、标签图、面料成分证明与款级证明需求，
     * 并清理不再被任何业务引用的物理文件。
     */
    @Transactional
    fun deleteQualification(request: QualificationDeleteBatchDTO): Int {
        val osns = request.osns.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (osns.isEmpty()) throw IllegalArgumentException("请至少选择一个款")

        val reportKeys = reportMapper.selectList(
            QueryWrapper<ProductQualificationReportEntity>().`in`("osn", osns)
        ).map { it.storageKey }
        val labelKeys = labelMapper.selectList(
            QueryWrapper<ProductQualificationLabelEntity>().`in`("osn", osns)
        ).map { it.storageKey }
        val fabricKeys = fabricMapper.selectList(
            QueryWrapper<ProductQualificationFabricEntity>().`in`("osn", osns)
        ).map { it.storageKey }

        var removed = reportMapper.delete(
            QueryWrapper<ProductQualificationReportEntity>().`in`("osn", osns)
        )
        removed += labelMapper.delete(
            QueryWrapper<ProductQualificationLabelEntity>().`in`("osn", osns)
        )
        removed += fabricMapper.delete(
            QueryWrapper<ProductQualificationFabricEntity>().`in`("osn", osns)
        )
        removed += qualificationMapper.delete(
            QueryWrapper<ProductQualificationEntity>().`in`("osn", osns)
        )

        (reportKeys + labelKeys + fabricKeys).distinct().forEach { deleteFileIfUnused(it) }
        return osns.size
    }

    /**
     * 单个/批量设置款级面料成分证明需求
     */
    @Transactional
    fun setFabricRequired(request: FabricRequiredBatchDTO, creator: String): Int {
        val osns = request.osns.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (osns.isEmpty()) throw IllegalArgumentException("请至少选择一个款")
        ensureProductsExist(osns)
        val value = if (request.required) 1 else 0
        var changed = 0
        osns.forEach { osn ->
            val existing = qualificationMapper.selectById(osn)
            when {
                existing == null -> {
                    qualificationMapper.insert(
                        ProductQualificationEntity(
                            osn = osn,
                            fabricProofRequired = value,
                            updateTime = LocalDateTime.now(),
                            creator = creator
                        )
                    )
                    changed++
                }
                existing.fabricProofRequired != value -> {
                    qualificationMapper.updateById(
                        existing.copy(fabricProofRequired = value, updateTime = LocalDateTime.now())
                    )
                    changed++
                }
            }
        }
        return changed
    }

    // ====================== 供导出服务使用 ======================

    /** 按款号取商品（保持传入顺序，跳过不存在的款） */
    fun productsByOsns(osns: List<String>): List<ProductEntity> {
        val keys = osns.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (keys.isEmpty()) return emptyList()
        val map = productMapper.selectList(
            QueryWrapper<ProductEntity>().`in`("osn", keys)
        ).associateBy { it.osn }
        return keys.mapNotNull { map[it] }
    }

    fun reportsByOsns(osns: List<String>): Map<String, List<ProductQualificationReportEntity>> =
        if (osns.isEmpty()) emptyMap() else reportMapper.selectList(
            QueryWrapper<ProductQualificationReportEntity>().`in`("osn", osns).orderByAsc("id")
        ).groupBy { it.osn }

    fun labelsByOsns(osns: List<String>): Map<String, List<ProductQualificationLabelEntity>> =
        if (osns.isEmpty()) emptyMap() else labelMapper.selectList(
            QueryWrapper<ProductQualificationLabelEntity>()
                .`in`("osn", osns)
                .orderByAsc("position", "id")
        ).groupBy { it.osn }

    /**
     * 导出用标签：手工标签优先；没有手工标签的款自动回退商品列表吊牌图，
     * 与详情/列表展示口径保持一致。
     */
    fun labelFilesForExport(osns: List<String>): Map<String, List<QualificationFileVO>> {
        val keys = osns.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (keys.isEmpty()) return emptyMap()
        val manualRows = labelsByOsns(keys)
        val autoByOsn = autoLabelFiles(keys.filter { manualRows[it].isNullOrEmpty() })
        return keys.associateWith { osn ->
            val manual = manualRows[osn].orEmpty()
            if (manual.isNotEmpty()) manual.map { it.toVO("") } else autoByOsn[osn].orEmpty()
        }
    }

    fun fabricFilesByOsns(osns: List<String>): Map<String, List<ProductQualificationFabricEntity>> =
        if (osns.isEmpty()) emptyMap() else fabricMapper.selectList(
            QueryWrapper<ProductQualificationFabricEntity>().`in`("osn", osns).orderByAsc("id")
        ).groupBy { it.osn }

    fun fabricRequiredByOsns(osns: List<String>): Map<String, Boolean> =
        if (osns.isEmpty()) emptyMap() else qualificationMapper.selectList(
            QueryWrapper<ProductQualificationEntity>().`in`("osn", osns)
        ).associate { it.osn to (it.fabricProofRequired == 1) }

    // ====================== 私有工具 ======================

    private fun requireOsn(raw: String?): String {
        val osn = raw.orEmpty().trim()
        if (osn.isEmpty()) throw IllegalArgumentException("款号(osn)不能为空")
        return osn
    }

    private fun requireProduct(osn: String) {
        val count = productMapper.selectCount(QueryWrapper<ProductEntity>().eq("osn", osn))
        if (count <= 0) throw IllegalArgumentException("商品列表中不存在该款（$osn），已拒绝资质操作")
    }

    /** 批量校验款号存在于商品列表，任一缺失即整体拒绝 */
    private fun ensureProductsExist(osns: List<String>) {
        if (osns.isEmpty()) return
        val existing = productMapper.selectList(
            QueryWrapper<ProductEntity>().select("osn").`in`("osn", osns)
        ).map { it.osn }.toSet()
        val missing = osns.filter { it !in existing }
        if (missing.isNotEmpty()) {
            throw IllegalArgumentException(
                "商品列表中不存在以下款，已拒绝资质操作：${missing.joinToString("、")}"
            )
        }
    }

    /**
     * 标签自动回退：商品列表吊牌图（hangtag）作为资质标签，
     * 仅在商品没有任何手工标签时使用。
     */
    private fun autoLabelFiles(osns: List<String>): Map<String, List<QualificationFileVO>> {
        val keys = osns.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (keys.isEmpty()) return emptyMap()
        // 同一款的吊牌图可能按颜色/SKU 重复登记，按内容 MD5（文件名）去重，避免标签重复展示
        val images = productImageService.listByOsnsAndType(keys, ImageType.HANGTAG)
            .distinctBy { "${it.osn}\u0000${fileMd5Of(it.url)}" }
        if (images.isEmpty()) return emptyMap()
        val files = displayFiles(
            images.map { DisplayFile(it.url, it.url.substringAfterLast('/'), imageContentType(it.url)) }
        )
        return images.mapIndexed { index, image -> image to files[index] }
            .groupBy { it.first.osn }
            .mapValues { (osn, rows) ->
                rows.mapIndexed { index, (image, file) ->
                    QualificationFileVO(
                        id = null,
                        osn = osn,
                        storageKey = image.url,
                        fileName = image.url.substringAfterLast('/'),
                        fileSize = 0,
                        contentType = imageContentType(image.url),
                        url = file.url,
                        thumbUrl = file.thumbUrl,
                        position = index + 1,
                        auto = true
                    )
                }
            }
    }

    /** 批量解析可访问 URL 与图片缩略图（PDF 缩略图由前端按首页渲染，这里留空） */
    private fun displayFiles(files: List<DisplayFile>): List<DisplayFileUrls> {
        if (files.isEmpty()) return emptyList()
        // 空 key 为「报告缺失」占位，不参与 URL 解析
        val keys = files.map { it.storageKey }.filter { it.isNotBlank() }.distinct()
        val urlByKey = if (keys.isEmpty()) emptyMap() else
            keys.zip(fileStorageService.resolveUrls(keys)).toMap()
        val imageKeys = files
            .filter { it.storageKey.isNotBlank() && isImageFile(it.fileName, it.contentType, it.storageKey) }
            .map { it.storageKey }
            .distinct()
        val thumbByKey = if (imageKeys.isEmpty()) emptyMap() else imageKeys.zip(
            fileStorageService.thumbnailUrls(imageKeys, FILE_THUMB_WIDTH, FILE_THUMB_HEIGHT)
        ).toMap()
        // 列表返回时异步预热缩略图，首次打开也不会同时解码所有原图
        imageKeys.forEach {
            productImageThumbnailService.warmUp(it, FILE_THUMB_WIDTH, FILE_THUMB_HEIGHT)
        }
        return files.map { file ->
            DisplayFileUrls(
                url = urlByKey[file.storageKey].orEmpty(),
                thumbUrl = thumbByKey[file.storageKey].orEmpty()
            )
        }
    }

    private fun isImageFile(fileName: String, contentType: String, storageKey: String): Boolean {
        if (contentType.lowercase().startsWith("image/")) return true
        val ext = fileName.substringAfterLast('.', "")
            .ifBlank { storageKey.substringAfterLast('.', "") }
            .lowercase()
        return ext in IMAGE_EXTENSIONS
    }

    /**
     * 文件内容 MD5：存储 key 为 md5.ext，取 URL 末段去掉扩展名即为 MD5；
     * 不符合该规则时回退为整个 URL，仅去重完全相同的地址。
     */
    private fun fileMd5Of(url: String): String {
        val path = url.substringBefore('?').substringBefore('#')
        val base = path.substringAfterLast('/').substringBeforeLast('.')
        return base.lowercase().ifBlank { path }
    }

    private fun imageContentType(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        else -> "image/jpeg"
    }

    /** 同一款 + 同一文件唯一一行（迁移后数据保证） */
    private fun findReportRow(osn: String, storageKey: String): ProductQualificationReportEntity? =
        reportMapper.selectList(
            QueryWrapper<ProductQualificationReportEntity>()
                .eq("osn", osn)
                .eq("storage_key", storageKey)
                .orderByAsc("id")
                .last("LIMIT 1")
        ).firstOrNull()

    /**
     * 写入/合并一份报告：同一款同一文件已存在时合并颜色/部位范围，缺省字段补齐。
     */
    private fun upsertReport(
        osn: String,
        storageKey: String,
        colors: List<String>,
        parts: List<String>,
        material: String,
        reportNo: String,
        fileName: String,
        fileSize: Long,
        contentType: String,
        creator: String
    ): Boolean {
        val existing = findReportRow(osn, storageKey)
        if (existing == null) {
            reportMapper.insert(
                ProductQualificationReportEntity(
                    osn = osn,
                    colors = colors,
                    parts = parts,
                    material = material,
                    reportNo = reportNo,
                    storageKey = storageKey,
                    fileName = fileName,
                    fileSize = fileSize,
                    contentType = contentType,
                    createTime = LocalDateTime.now(),
                    creator = creator
                )
            )
            return true
        }
        val next = existing.copy(
            colors = mergeScope(existing.colors, colors),
            parts = mergeScope(existing.parts, parts),
            material = existing.material.ifBlank { material },
            reportNo = existing.reportNo.ifBlank { reportNo },
            fileName = existing.fileName.ifBlank { fileName },
            fileSize = if (existing.fileSize > 0) existing.fileSize else fileSize,
            contentType = existing.contentType.ifBlank { contentType }
        )
        if (next == existing) return false
        reportMapper.updateById(next)
        return true
    }

    /** 删除已被本次颜色/部位范围覆盖的「报告缺失」占位 */
    private fun deletePlaceholders(osn: String, colors: List<String>, parts: List<String>) {
        reportMapper.selectList(
            QueryWrapper<ProductQualificationReportEntity>()
                .eq("osn", osn)
                .eq("storage_key", "")
        ).filter { covers(colors, it.colors) && covers(parts, it.parts) }
            .forEach { reportMapper.deleteById(it.id) }
    }

    /** scope 是否覆盖 target；空 scope 表示全部 */
    private fun covers(scope: List<String>, target: List<String>): Boolean = when {
        target.isEmpty() -> scope.isEmpty()
        scope.isEmpty() -> true
        else -> target.all { it in scope }
    }

    private fun detectReportNoCached(
        storageKey: String,
        fileName: String?,
        cache: MutableMap<String, String>
    ): String {
        cache[storageKey]?.let { return it }
        return reportNoDetector.detect(storageKey, fileName).also { cache[storageKey] = it }
    }

    /**
     * 删除业务行后清理物理文件：同一 key 可能被其它款/条目复用，
     * 资质表无引用时再交给存储服务判断商品图等其他业务是否仍在引用。
     */
    private fun deleteFileIfUnused(rawKey: String) {
        val key = fileStorageService.normalizeKey(rawKey)
        if (key.isBlank()) return
        val usedInQualification =
            reportMapper.selectCount(
                QueryWrapper<ProductQualificationReportEntity>().eq("storage_key", key)
            ) > 0 ||
                labelMapper.selectCount(
                    QueryWrapper<ProductQualificationLabelEntity>().eq("storage_key", key)
                ) > 0 ||
                fabricMapper.selectCount(
                    QueryWrapper<ProductQualificationFabricEntity>().eq("storage_key", key)
                ) > 0
        if (usedInQualification) return
        fileStorageService.deleteIfUnused(key)
    }

    private fun normalize(values: List<String>?): List<String> =
        values.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /** 颜色/部位多选归一：去空白、去重；空列表表示全部 */
    private fun scopeValues(values: List<String>): List<String> =
        values.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /** 合并颜色/部位范围：任一侧为空（全部）时保持全部 */
    private fun mergeScope(current: List<String>, incoming: List<String>): List<String> =
        if (current.isEmpty() || incoming.isEmpty()) emptyList() else (current + incoming).distinct()

    private fun formatTime(value: Any?): String? = when (value) {
        null -> null
        is LocalDateTime -> value.format(TIME_FORMAT)
        is java.sql.Timestamp -> value.toLocalDateTime().format(TIME_FORMAT)
        else -> value.toString()
    }

    private data class DisplayFile(
        val storageKey: String,
        val fileName: String,
        val contentType: String
    )

    private data class DisplayFileUrls(
        val url: String,
        val thumbUrl: String
    )

    private fun ProductQualificationReportEntity.toVO(url: String, thumbUrl: String = "") =
        QualificationReportVO(
            id = id,
            osn = osn,
            colors = colors,
            parts = parts,
            color = colors.joinToString("、"),
            part = parts.joinToString("、"),
            material = material,
            reportNo = reportNo,
            storageKey = storageKey,
            fileName = fileName,
            fileSize = fileSize,
            contentType = contentType,
            url = url,
            thumbUrl = thumbUrl,
            createTime = createTime?.format(TIME_FORMAT),
            creator = creator
        )

    private fun ProductQualificationLabelEntity.toVO(url: String, thumbUrl: String = "") =
        QualificationFileVO(
            id = id,
            osn = osn,
            storageKey = storageKey,
            fileName = fileName,
            fileSize = fileSize,
            contentType = contentType,
            url = url,
            thumbUrl = thumbUrl,
            position = position,
            createTime = createTime?.format(TIME_FORMAT),
            creator = creator
        )

    private fun ProductQualificationFabricEntity.toVO(url: String, thumbUrl: String = "") =
        QualificationFileVO(
            id = id,
            osn = osn,
            storageKey = storageKey,
            fileName = fileName,
            fileSize = fileSize,
            contentType = contentType,
            url = url,
            thumbUrl = thumbUrl,
            createTime = createTime?.format(TIME_FORMAT),
            creator = creator
        )

    companion object {
        /** 质检报告部位预设，实际使用过的自定义部位也会并入下拉选项 */
        val PART_PRESETS = listOf(
            "面料", "里料", "填充物", "辅料",
            "主料1", "配料", "针织面料", "大衣", "大衣面料", "面料A",
            "毛领", "毛边", "毛球", "披肩"
        )

        /** 部位材质预设（唯品会质检报告常见成分），实际使用过的材质也会并入候选 */
        val MATERIAL_PRESETS = listOf(
            "100%绵羊毛",
            "100%兔毛",
            "100%狐狸毛",
            "100%狐狸毛皮",
            "90%白鸭绒",
            "90%鸭绒",
            "95%白鹅绒",
            "兔毛",
            "狐狸毛",
            "狐狸毛皮",
            "貉子毛",
            "水貂皮毛",
            "47.5%绵羊毛 35.6%锦纶 11.6%兔毛+其他特种动物毛 5.3%山羊绒",
            "64.5%绵羊毛 24.3%聚酯纤维 9.1%其他纤维 2.1%山羊绒(连接线除外）",
            "65.0%绵羊毛26.5%聚酯纤维4.7%兔毛3.8%其他纤维(连接线除外)",
            "79.3%绵羊毛 15.1%锦纶 5.6%特种动物纤维（狐狸毛） （连接线除外）",
            "43%聚酯纤维 37.4%腈纶 10.3%锦纶 5.2%绵羊毛 4.1%氨纶",
            "42.3%腈纶 31.1%聚酯纤维 26.6%锦纶"
        )

        private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
        private const val FILE_THUMB_WIDTH = 128
        private const val FILE_THUMB_HEIGHT = 128
        private const val PRODUCT_THUMB_WIDTH = 128
        private const val PRODUCT_THUMB_HEIGHT = 160
    }
}

/** 报告文件下载流（文件名已按「款号-报告编号」生成） */
data class QualificationReportDownloadFile(
    val fileName: String,
    val contentType: String,
    val size: Long,
    val stream: InputStream
)
