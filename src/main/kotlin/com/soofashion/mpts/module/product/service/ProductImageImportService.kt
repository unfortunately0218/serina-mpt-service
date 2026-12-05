package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.product.dao.ProductImageMapper
import com.soofashion.mpts.module.product.dao.ProductMapper
import com.soofashion.mpts.module.product.dto.ImportResult
import com.soofashion.mpts.module.product.entity.ProductEntity
import com.soofashion.mpts.module.product.entity.ProductImageEntity
import com.soofashion.mpts.module.product.entity.ProductImageEntity.ImageType
import com.soofashion.mpts.module.storage.service.FileStorageService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import java.io.ByteArrayInputStream
import java.time.LocalDateTime
import java.util.zip.ZipInputStream
import javax.imageio.ImageIO

/**
 * 商品图片导入服务（zip 压缩包）
 *
 * 压缩包目录结构（两种形态）：
 * 1. 一级目录为任意数字（品牌SN等，只有一个），二级目录为款号，三级为 SKU 颜色目录（可选）：
 *    10201524/X4306007/601.jpg 、 10201524/X4306007/X4306007399/1.jpg
 * 2. 一级目录直接为款号（二级为 SKU 颜色目录，可选）：
 *    X4306007/601.jpg 、 X4306007/X4306007399/1.jpg
 *
 * 图号命名（非美妆类规则）：
 * - 1~22   商品展示图（主图，1号必传，1-12 张）
 * - 30     推荐图（原透明底图，png，100-600KB）
 * - 50     列表图（必传 1 张，950*1200，jpg/jpeg，<=1024KB）
 * - 601~650 商品详情图（0-50 张）
 * - 826~830 实物吊牌&标签图（0-5 张）
 */
@Service
class ProductImageImportService(
    private val productMapper: ProductMapper,
    private val productImageMapper: ProductImageMapper,
    private val fileStorageService: FileStorageService
) {

    /** 单图大小上限（字节），1024KB */
    private val maxSizeBytes = 1024 * 1024L

    /** 推荐图大小下限/上限 */
    private val transparentMinSize = 100 * 1024L
    private val transparentMaxSize = 600 * 1024L

    /** 列表图尺寸：950*1200（容差 5px） */
    private val listWidth = 950
    private val listHeight = 1200
    private val listTolerance = 5

    /** 主图数量限制 */
    private val mainMaxCount = 12
    private val mainRequiredNo = 1 // 1号图必传

    private val imageNoPattern = Regex("""^(\d{1,3})\.(jpg|jpeg|png)$""", RegexOption.IGNORE_CASE)

    /** 解析出的单张图片 */
    private data class ParsedImage(
        val osn: String,
        val skuDir: String?,
        val imgNo: Int,
        val ext: String,
        val bytes: ByteArray
    )

    /**
     * 导入 zip 图片
     *
     * 校验全部通过后，删除该款已有图片并以压缩包内容为准重建。
     */
    @Transactional
    fun importZip(file: MultipartFile): ImportResult {
        val errors = mutableListOf<String>()

        val imagesByOsn = LinkedHashMap<String, MutableList<ParsedImage>>()

        try {
            ZipInputStream(file.inputStream).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val name = entry.name.replace('\\', '/')
                    if (!entry.isDirectory && name.matches(Regex(""".*\.(jpg|jpeg|png)$""", RegexOption.IGNORE_CASE))) {
                        val parts = name.split("/")
                        val fileName = parts.last()
                        val m = imageNoPattern.find(fileName)

                        if (m == null) {
                            errors += "文件命名不合法（需为数字图号.jpg/jpeg/png）：$name"
                        } else {
                            val osn = resolveOsn(parts)
                            if (osn == null) {
                                errors += "无法识别款号（目录层级不支持）：$name"
                            } else {
                                val skuDir = resolveSkuDir(parts)
                                val bytes = zis.readNBytes(maxSizeBytes.toInt() + 1) // 多读 1 字节用于超限判断
                                if (bytes.size > maxSizeBytes && m.groupValues[1].toInt() != 30) {
                                    errors += "$name：文件大小超过 1024KB"
                                } else {
                                    imagesByOsn.getOrPut(osn) { mutableListOf() }.add(
                                        ParsedImage(
                                            osn = osn,
                                            skuDir = skuDir,
                                            imgNo = m.groupValues[1].toInt(),
                                            ext = m.groupValues[2].lowercase(),
                                            bytes = bytes
                                        )
                                    )
                                }
                            }
                        }
                    }
                    entry = zis.nextEntry
                }
            }
        } catch (e: Exception) {
            throw IllegalArgumentException("无法解析 zip 文件：${e.message}")
        }

        if (imagesByOsn.isEmpty() && errors.isEmpty()) {
            return ImportResult.failure("压缩包中没有图片文件")
        }
        if (errors.isNotEmpty()) {
            return ImportResult.failure(errors)
        }

        // ===== 第二遍：按款校验（图片规格 + 数量） =====
        val needSave = mutableMapOf<String, List<ParsedImage>>()
        for ((osn, images) in imagesByOsn) {
            validateOsnImages(osn, images, errors)
            needSave[osn] = images
        }
        if (errors.isNotEmpty()) {
            return ImportResult.failure(errors)
        }

        // ===== 第三遍：存储 + 入库（先清旧图，压缩包为准） =====
        var created = 0
        for ((osn, images) in needSave) {
            // 1. 先删除该款旧图（DB 记录 + 无引用时才清理存储文件）
            val oldKeys = productImageMapper.selectList(
                QueryWrapper<ProductImageEntity>().eq("osn", osn)
            ).map { it.url }
            productImageMapper.delete(
                QueryWrapper<ProductImageEntity>().eq("osn", osn)
            )
            oldKeys.forEach { runCatching { fileStorageService.deleteIfUnused(it) } }
            // 2. 图片按图号排序，以内容 MD5 作为 key（md5.ext）；DB 只存内容地址
            images.sortedBy { it.imgNo }.forEach { img ->
                val contentType = if (img.ext == "png") "image/png" else "image/jpeg"
                val key = fileStorageService.contentKeyOf(img.bytes, "image.${img.ext}")
                fileStorageService.store(key, img.bytes, contentType)

                productImageMapper.insert(
                    ProductImageEntity(
                        osn = osn,
                        // 颜色目录即该颜色的货号(msn)，落库归属避免依赖 URL 推导
                        msn = img.skuDir,
                        imageType = mapImageType(img.imgNo),
                        url = key,
                        position = img.imgNo,
                        createTime = LocalDateTime.now(),
                        creator = "import"
                    )
                )
                created++
            }
        }

        return ImportResult(
            success = true,
            message = "图片导入完成：共 ${needSave.size} 个款、$created 张图片",
            createdImages = created
        )
    }

    // ====================== 解析 ======================

    /**
     * 从路径解析款号：
     * - 深度 2（款号/文件）：一级为款号
     * - 深度 3（一级/款号/文件 或 款号/SKU目录/文件）：一级为纯数字 -> 款号在二级；否则一级即款号
     * - 深度 4（一级/款号/SKU目录/文件）：款号在二级
     */
    private fun resolveOsn(parts: List<String>): String? = when (parts.size) {
        2 -> parts[0]
        3 -> if (parts[0].all { it.isDigit() }) parts[1] else parts[0]
        4 -> parts[1]
        else -> null
    }

    /**
     * 从路径解析 SKU 颜色目录（色图所在目录），款图返回 null
     */
    private fun resolveSkuDir(parts: List<String>): String? = when (parts.size) {
        3 -> if (parts[0].all { it.isDigit() }) null else parts[1]
        4 -> parts[2]
        else -> null
    }

    private fun imgNoOf(raw: String): Int = raw.toInt()

    /**
     * 图号 -> 图片类型（非美妆类规则）
     */
    private fun mapImageType(imgNo: Int): ImageType = when {
        imgNo in 1..22 -> ImageType.MAIN
        imgNo == 30 -> ImageType.TRANSPARENT
        imgNo == 50 -> ImageType.LIST
        imgNo in 601..650 -> ImageType.DETAIL
        imgNo in 826..830 -> ImageType.HANGTAG
        else -> ImageType.DETAIL
    }

    // ====================== 校验 ======================

    private fun validateOsnImages(osn: String, images: List<ParsedImage>, errors: MutableList<String>) {
        // 1. 商品必须已存在（先导入 Excel 资料）
        val productExist = productMapper.selectCount(
            QueryWrapper<ProductEntity>().eq("osn", osn)
        ) > 0
        if (!productExist) {
            errors += "款号 $osn 在商品表中不存在，请先导入商品资料"
            return
        }

        // 2. 逐文件校验格式/大小/尺寸
        val fileErrors = mutableListOf<String>()
        images.forEach { img ->
            validateFile(img, fileErrors)
        }
        if (fileErrors.isNotEmpty()) {
            errors.addAll(fileErrors)
            return
        }

        // 3. 数量校验：款图（无 SKU 目录）与色图（按 SKU 目录分组）
        val osnPrefix = "款号 $osn"
        val detailImages = images.filter { it.skuDir == null && it.imgNo in 601..650 }
        if (detailImages.size > 50) errors += "$osnPrefix：商品详情图数量 ${detailImages.size} 超过上限 50"

        val hangtagImages = images.filter { it.skuDir == null && it.imgNo in 826..830 }
        if (hangtagImages.size > 5) errors += "$osnPrefix：实物吊牌图数量 ${hangtagImages.size} 超过上限 5"

        val skuGroups = images.filter { it.skuDir != null }.groupBy { it.skuDir!! }
        skuGroups.forEach { (skuDir, skuImages) ->
            val prefix = "$osnPrefix / $skuDir"
            val mainNos = skuImages.filter { it.imgNo in 1..22 }.map { it.imgNo }
            if (mainNos.size > mainMaxCount) errors += "$prefix：主图数量 ${mainNos.size} 超过上限 $mainMaxCount"
            if (mainNos.none { it == mainRequiredNo }) {
                errors += "$prefix：缺少 1 号主图（必传）"
            }
            val listCount = skuImages.count { it.imgNo == 50 }
            if (listCount == 0) errors += "$prefix：缺少列表图（50号，必传 1 张）"
            if (listCount > 1) errors += "$prefix：列表图超过 1 张"
            val transparentCount = skuImages.count { it.imgNo == 30 }
            if (transparentCount > 1) errors += "$prefix：推荐图（30号）超过 1 张"
        }
    }

    private fun validateFile(img: ParsedImage, errors: MutableList<String>) {
        val label = "${img.osn}${if (img.skuDir != null) "/${img.skuDir}" else ""}/${img.imgNo}.${img.ext}"

        // 图号是否属于合法集合
        if (img.imgNo !in VALID_IMAGE_NOS) {
            errors += "$label：图号 ${img.imgNo} 不属于非美妆类图片图号（1-22/30/50/601-650/826-830）"
            return
        }

        // 大小校验
        val size = img.bytes.size.toLong()
        when (mapImageType(img.imgNo)) {
            ImageType.TRANSPARENT -> {
                if (img.ext != "png") errors += "$label：推荐图（30号）必须为 png 格式"
                if (size < transparentMinSize || size > transparentMaxSize) {
                    errors += "$label：推荐图大小需在 100KB-600KB 之间，当前 ${size / 1024}KB"
                }
            }
            else -> if (size > maxSizeBytes) errors += "$label：文件大小超过 1024KB（当前 ${size / 1024}KB）"
        }

        // 尺寸校验：仅列表图严格要求 950*1200
        if (img.imgNo == 50) {
            val (w, h) = readImageSize(img.bytes)
            if (w == null || h == null) {
                errors += "$label：无法读取图片尺寸（文件可能损坏）"
            } else if (kotlin.math.abs(w - listWidth) > listTolerance || kotlin.math.abs(h - listHeight) > listTolerance) {
                errors += "$label：列表图尺寸必须为 950*1200，当前 ${w}*${h}"
            }
        }
    }

    private fun readImageSize(bytes: ByteArray): Pair<Int?, Int?> {
        return try {
            val img = ImageIO.read(ByteArrayInputStream(bytes)) ?: return null to null
            img.width to img.height
        } catch (e: Exception) {
            null to null
        }
    }

    companion object {
        /** 非美妆类合法图号集合 */
        private val VALID_IMAGE_NOS: Set<Int> = buildSet {
            addAll(1..22)
            add(30)
            add(50)
            addAll(601..650)
            addAll(826..830)
        }
    }
}
