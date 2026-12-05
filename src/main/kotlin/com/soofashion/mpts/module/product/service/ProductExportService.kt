package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.product.dao.ProductImageMapper
import com.soofashion.mpts.module.product.entity.ProductEntity
import com.soofashion.mpts.module.product.entity.ProductImageEntity
import com.soofashion.mpts.module.product.entity.ProductImageEntity.ImageType
import com.soofashion.mpts.module.storage.service.FileStorageService
import org.apache.poi.ss.usermodel.BorderStyle
import org.apache.poi.ss.usermodel.CellStyle
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.HorizontalAlignment
import org.apache.poi.ss.usermodel.IndexedColors
import org.apache.poi.ss.usermodel.VerticalAlignment
import org.apache.poi.ss.util.CellRangeAddress
import org.apache.poi.xssf.streaming.SXSSFWorkbook
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO

/**
 * 商品导出：Excel 资料 + 唯品会图片导入包
 */
@Service
class ProductExportService(
    private val productImageMapper: ProductImageMapper,
    private val fileStorageService: FileStorageService
) {

    private val log = LoggerFactory.getLogger(ProductExportService::class.java)

    /**
     * 导出商品资料 Excel（单 sheet，含列表展示的全部字段）
     *
     * @param onProgress 进度回调（百分比, 描述）
     */
    fun exportExcel(
        products: List<ProductEntity>,
        onProgress: ((Int, String) -> Unit)? = null
    ): ByteArray {
        val headers = listOf(
            "商品编码", "商品名称", "款号", "货号", "季节", "品类", "品牌SN",
            "品牌名称", "标签", "是否可补", "货期(天)", "补货起订量", "市场价", "销售价", "状态",
            "创建时间", "更新时间"
        )
        val widths = listOf(18, 36, 16, 16, 12, 14, 14, 18, 24, 10, 10, 14, 12, 12, 8, 20, 20)

        val workbook = SXSSFWorkbook(200)
        try {
            val sheet = workbook.createSheet("商品资料")
            val headerStyle = createHeaderStyle(workbook)
            val priceStyle = workbook.createCellStyle().apply {
                dataFormat = workbook.createDataFormat().getFormat("#,##0.00")
            }

            val headerRow = sheet.createRow(0)
            headers.forEachIndexed { index, title ->
                headerRow.createCell(index).apply {
                    setCellValue(title)
                    cellStyle = headerStyle
                }
            }

            products.forEachIndexed { index, product ->
                if (index % 200 == 0) {
                    onProgress?.invoke(
                        10 + index * 80 / products.size.coerceAtLeast(1),
                        "正在生成 Excel（${index}/${products.size}）"
                    )
                }
                val row = sheet.createRow(index + 1)
                row.createCell(0).setCellValue(product.productCode)
                row.createCell(1).setCellValue(product.name)
                row.createCell(2).setCellValue(product.osn)
                row.createCell(3).setCellValue(product.msn ?: "")
                row.createCell(4).setCellValue(product.seasons)
                row.createCell(5).setCellValue(product.category)
                row.createCell(6).setCellValue(product.brandSn)
                row.createCell(7).setCellValue(product.brandName)
                row.createCell(8).setCellValue(product.tags.joinToString(", "))
                row.createCell(9).setCellValue(if (product.replenishable) "是" else "否")
                row.createCell(10).setCellValue(product.leadTimeDays.toDouble())
                row.createCell(11).setCellValue(product.replenishMoq.toDouble())
                row.createCell(12).apply {
                    setCellValue(product.marketPrice.toDouble())
                    cellStyle = priceStyle
                }
                row.createCell(13).apply {
                    setCellValue(product.salePrice.toDouble())
                    cellStyle = priceStyle
                }
                row.createCell(14).setCellValue(if (product.status == 1) "上架" else "下架")
                row.createCell(15).setCellValue(product.createTime?.format(DATE_TIME) ?: "")
                row.createCell(16).setCellValue(product.updateTime?.format(DATE_TIME) ?: "")
            }

            widths.forEachIndexed { index, width -> sheet.setColumnWidth(index, width * 256) }
            sheet.createFreezePane(0, 1)
            sheet.setAutoFilter(CellRangeAddress(0, 0, 0, headers.lastIndex))

            val out = ByteArrayOutputStream()
            workbook.write(out)
            return out.toByteArray()
        } finally {
            workbook.close()
        }
    }

    /**
     * 流式写出唯品会图片导入包，目录结构：[品牌SN/]款号/[SKU颜色目录/]图号.ext
     *
     * - 品牌SN 为纯数字时作为一级目录，导入端据此识别款号层级；
     * - SKU 颜色目录优先取 image.msn，历史导入数据从存储 key 中款号后的子目录解析；
     * - 图号按图片类型重新编排：主图 1-22、推荐图 30、列表图 50、详情图 601-650、吊牌图 826-830。
     *
     * @param onProgress 进度回调（百分比, 描述）
     * @return 实际写入压缩包的图片数量
     */
    fun writeImageZip(
        products: List<ProductEntity>,
        output: OutputStream,
        onProgress: ((Int, String) -> Unit)? = null
    ): Int {
        val exportProducts = products.distinctBy { it.osn }
        val osns = exportProducts.map { it.osn }.filter { it.isNotBlank() }.distinct()
        val imagesByOsn = if (osns.isEmpty()) {
            emptyMap()
        } else {
            productImageMapper.selectList(
                QueryWrapper<ProductImageEntity>()
                    .`in`("osn", osns)
                    .orderByAsc("position")
                    .orderByAsc("id")
            ).groupBy { it.osn }
        }

        var exported = 0
        var skipped = 0
        val writtenDirs = mutableSetOf<String>()
        val writtenFiles = mutableSetOf<String>()

        ZipOutputStream(output, Charsets.UTF_8).use { zos ->
            fun ensureDir(path: String) {
                if (writtenDirs.add(path)) {
                    zos.putNextEntry(ZipEntry(path))
                    zos.closeEntry()
                }
            }

            for ((index, product) in exportProducts.withIndex()) {
                if (index % 20 == 0) {
                    onProgress?.invoke(
                        10 + index * 80 / exportProducts.size.coerceAtLeast(1),
                        "正在打包图片（${index}/${exportProducts.size} 个商品）"
                    )
                }
                val osnDir = sanitizePath(product.osn)
                if (osnDir.isBlank()) continue
                val brandDir = product.brandSn.trim()
                    .takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
                    ?.let { sanitizePath(it) }
                    ?.takeIf { it.isNotBlank() }
                val rootDir = if (brandDir != null) "$brandDir/$osnDir" else osnDir
                ensureDir("$rootDir/")

                val images = imagesByOsn[product.osn].orEmpty()
                    .mapNotNull { image ->
                        val key = fileStorageService.normalizeKey(image.url)
                        if (key.isBlank()) {
                            skipped++
                            null
                        } else {
                            ExportImage(image, key, resolveSkuDir(image, product.osn, key))
                        }
                    }
                    .sortedWith(compareBy({ it.image.position }, { it.image.id }))

                for ((skuDir, dirImages) in images.groupBy { it.skuDir }) {
                    val dirPath = buildString {
                        append(rootDir).append('/')
                        if (!skuDir.isNullOrBlank()) append(sanitizePath(skuDir)).append('/')
                    }
                    ensureDir(dirPath)

                    for (type in ImageType.entries) {
                        val typeImages = dirImages.filter { it.image.imageType == type }
                        if (typeImages.isEmpty()) continue
                        val numbers = imageNumberRange(type)
                        var nextNo = numbers.first
                        for (image in typeImages) {
                            if (nextNo > numbers.last) {
                                skipped++
                                log.warn(
                                    "图片数量超出唯品会图号区间，已跳过 osn={}, dir={}, type={}",
                                    product.osn, skuDir, type.value
                                )
                                continue
                            }
                            val payload = readImagePayload(image.key, type)
                            if (payload == null) {
                                skipped++
                                continue
                            }
                            val entryName = "$dirPath$nextNo.${payload.second}"
                            if (!writtenFiles.add(entryName)) {
                                skipped++
                                continue
                            }
                            zos.putNextEntry(ZipEntry(entryName))
                            zos.write(payload.first)
                            zos.closeEntry()
                            nextNo++
                            exported++
                        }
                    }
                }
            }
        }
        log.info("商品图片包导出完成：{} 个商品，{} 张图片，跳过 {} 张", exportProducts.size, exported, skipped)
        return exported
    }

    private data class ExportImage(
        val image: ProductImageEntity,
        val key: String,
        val skuDir: String?
    )

    /**
     * SKU 颜色目录：image.msn 优先；历史导入数据从 key 中款号后的子目录解析。
     * 与前端归属判定一致，仅当款号后至少还有「目录 + 文件名」两段时取第一段。
     */
    private fun resolveSkuDir(image: ProductImageEntity, osn: String, key: String): String? {
        val explicit = image.msn?.trim()
        if (!explicit.isNullOrEmpty()) return sanitizePath(explicit).ifBlank { null }
        val path = key.trim().replace(Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*://[^/]*"""), "")
        val segments = path.split('/', '\\').filter { it.isNotBlank() }
        val cleaned = if (segments.firstOrNull() == "uploads") segments.drop(1) else segments
        val osnIndex = cleaned.indexOf(osn)
        if (osnIndex < 0) return null
        val after = cleaned.subList(osnIndex + 1, cleaned.size)
        if (after.size < 2) return null
        return sanitizePath(after[0]).ifBlank { null }
    }

    /** 唯品会图号区间（每类型内按 position 顺序编号） */
    private fun imageNumberRange(type: ImageType): IntRange = when (type) {
        ImageType.MAIN -> 1..22
        ImageType.TRANSPARENT -> 30..30
        ImageType.LIST -> 50..50
        ImageType.DETAIL -> 601..650
        ImageType.HANGTAG -> 826..830
    }

    /**
     * 读取图片内容并归一化为导入包允许的扩展名：
     * 推荐图（30号）必须为 png，其余保留 jpg/jpeg/png，非标准格式尝试转码。
     */
    private fun readImagePayload(key: String, type: ImageType): Pair<ByteArray, String>? {
        val bytes = try {
            fileStorageService.open(key).use { it.readBytes() }
        } catch (e: Exception) {
            log.warn("导出商品图片失败 key={}: {}", key, e.message)
            return null
        }
        val ext = key.substringAfterLast('.', "").lowercase()
        val standard = ext == "jpg" || ext == "jpeg" || ext == "png"
        if (standard && (type != ImageType.TRANSPARENT || ext == "png")) return bytes to ext

        val decoded = runCatching { ImageIO.read(ByteArrayInputStream(bytes)) }.getOrNull()
        val target = if (type == ImageType.TRANSPARENT) "png" else "jpg"
        val converted = decoded?.let { runCatching { encodeImage(it, target) }.getOrNull() }
        return if (converted != null) converted to target else bytes to ext.ifBlank { "jpg" }
    }

    private fun encodeImage(source: BufferedImage, format: String): ByteArray? {
        val image = if (format == "jpg" && source.type != BufferedImage.TYPE_INT_RGB) {
            BufferedImage(source.width, source.height, BufferedImage.TYPE_INT_RGB).apply {
                createGraphics().apply {
                    color = Color.WHITE
                    fillRect(0, 0, source.width, source.height)
                    drawImage(source, 0, 0, null)
                    dispose()
                }
            }
        } else {
            source
        }
        val out = ByteArrayOutputStream()
        return if (ImageIO.write(image, format, out)) out.toByteArray() else null
    }

    private fun createHeaderStyle(workbook: SXSSFWorkbook): CellStyle {
        val font = workbook.createFont().apply { bold = true }
        return workbook.createCellStyle().apply {
            setFont(font)
            fillForegroundColor = IndexedColors.GREY_25_PERCENT.index
            fillPattern = FillPatternType.SOLID_FOREGROUND
            alignment = HorizontalAlignment.CENTER
            verticalAlignment = VerticalAlignment.CENTER
            borderBottom = BorderStyle.THIN
        }
    }

    private fun sanitizePath(raw: String): String =
        raw.trim().replace(Regex("""[\\/:*?"<>|]"""), "_").trim('.', ' ')

    companion object {
        private val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    }
}
