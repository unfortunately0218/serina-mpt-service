package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.product.dao.ProductImageMapper
import com.soofashion.mpts.module.product.entity.ProductEntity
import com.soofashion.mpts.module.product.entity.ProductImageEntity
import com.soofashion.mpts.module.product.entity.ProductImageEntity.ImageType
import com.soofashion.mpts.module.product.vo.ProductListVO
import com.soofashion.mpts.module.product.vo.ProductSkuPriceVO
import com.soofashion.mpts.module.storage.service.FileStorageService
import org.apache.poi.ss.usermodel.BorderStyle
import org.apache.poi.ss.usermodel.CellStyle
import org.apache.poi.ss.usermodel.ClientAnchor
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.HorizontalAlignment
import org.apache.poi.ss.usermodel.IndexedColors
import org.apache.poi.ss.usermodel.VerticalAlignment
import org.apache.poi.ss.usermodel.Workbook
import org.apache.poi.ss.util.CellRangeAddress
import org.apache.poi.xssf.streaming.SXSSFWorkbook
import org.apache.poi.xssf.usermodel.XSSFClientAnchor
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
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

    /** 远程商品图下载（唯品会图片 CDN，需带常见 UA） */
    private val imageHttp: HttpClient = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(Duration.ofSeconds(8))
        .build()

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

    /**
     * 导出货盘表：一行一个货号（颜色），带列表主图；列表里合并展示的单元格全部拆成独立列
     * （价格拆最低/最高、库存拆合计/云仓/主仓/进货仓、保留拆多列、标签拆多列、时间拆创建/更新）。
     * 价格与库存按该货号聚合，款级字段逐行重复。
     */
    fun exportOfferingSheet(
        rows: List<ProductListVO>,
        fields: List<OfferingField> = OfferingFields.ALL,
        onProgress: ((Int, String) -> Unit)? = null
    ): ByteArray {
        val columns = fields.ifEmpty { OfferingFields.ALL }
        val imageCol = columns.indexOfFirst { it.key == "image" }
        val hasImage = imageCol >= 0

        val imagesByOsn =
            if (hasImage) loadListImages(rows.map { it.product.osn }.distinct()) else emptyMap()

        val workbook = XSSFWorkbook()
        try {
            val sheet = workbook.createSheet("货盘表")
            val headerFont = workbook.createFont().apply { bold = true }
            val headerStyle = workbook.createCellStyle().apply {
                setFont(headerFont)
                fillForegroundColor = IndexedColors.GREY_25_PERCENT.index
                fillPattern = FillPatternType.SOLID_FOREGROUND
                alignment = HorizontalAlignment.CENTER
                verticalAlignment = VerticalAlignment.CENTER
                wrapText = true
                borderBottom = BorderStyle.THIN
            }
            // 正文统一：自动换行 + 垂直居中；价格列在此基础上叠加金额格式
            val bodyStyle = workbook.createCellStyle().apply {
                wrapText = true
                verticalAlignment = VerticalAlignment.CENTER
            }
            val priceStyle = workbook.createCellStyle().apply {
                wrapText = true
                verticalAlignment = VerticalAlignment.CENTER
                dataFormat = workbook.createDataFormat().getFormat("#,##0.00")
            }
            val headerRow = sheet.createRow(0)
            columns.forEachIndexed { index, field ->
                headerRow.createCell(index).apply {
                    setCellValue(field.title)
                    cellStyle = headerStyle
                }
            }
            headerRow.heightInPoints = 22f

            val drawing = sheet.createDrawingPatriarch()
            // 一行一个货号（颜色）：一个款有多个货号，价格/库存按该货号聚合，款级信息逐行重复
            val units = rows.flatMap { offeringUnits(it) }
            units.forEachIndexed { index, unit ->
                if (index % 50 == 0) {
                    onProgress?.invoke(
                        10 + index * 80 / units.size.coerceAtLeast(1),
                        "正在生成货盘表（${index}/${units.size}）"
                    )
                }
                val row = unit.row
                val product = row.product
                val sheetRow = sheet.createRow(index + 1)
                // 勾选主图时行高按 3:4 加高，保证图片按 950×1200 比例完整显示
                sheetRow.heightInPoints = if (hasImage) OFFERING_IMAGE_ROW_HEIGHT else 62f
                // 主图列：按单元格大小锚定，图片在行高内等比铺满；未勾选主图时不建锚点
                val anchor = if (hasImage) {
                    XSSFClientAnchor(0, 0, 0, 0, imageCol, index + 1, imageCol + 1, index + 2).apply {
                        anchorType = ClientAnchor.AnchorType.MOVE_AND_RESIZE
                    }
                } else {
                    null
                }

                val skus = unit.skus
                val tags = product.tags
                val reserved = row.reserved

                fun priceCell(col: Int, min: Boolean, values: List<java.math.BigDecimal?>) {
                    val cell = sheetRow.createCell(col)
                    val nums = values.filterNotNull().map { it.toDouble() }
                    if (nums.isEmpty()) {
                        cell.setCellValue("")
                    } else {
                        cell.setCellValue(if (min) nums.min() else nums.max())
                    }
                    cell.cellStyle = priceStyle
                }

                // 按勾选维度动态生成列，列序与 OfferingFields.ALL 声明顺序一致
                columns.forEachIndexed { col, field ->
                    when (field.key) {
                        "image" -> sheetRow.createCell(col).setCellValue("")
                        "name" -> sheetRow.createCell(col).setCellValue(product.name)
                        "spuId" -> sheetRow.createCell(col).setCellValue(product.spuId ?: "")
                        "osn" -> sheetRow.createCell(col).setCellValue(product.osn)
                        "msn" -> sheetRow.createCell(col).setCellValue(unit.msn)
                        "color" -> sheetRow.createCell(col).setCellValue(unit.color)
                        "seasons" -> sheetRow.createCell(col).setCellValue(row.product.seasons)
                        "category" -> sheetRow.createCell(col).setCellValue(product.category)
                        "brandSn" -> sheetRow.createCell(col).setCellValue(product.brandSn)
                        "brandName" -> sheetRow.createCell(col).setCellValue(product.brandName)
                        "supplier" -> sheetRow.createCell(col).setCellValue(product.supplier)
                        "supplierCode" -> sheetRow.createCell(col).setCellValue(product.supplierCode)
                        "offlineStyle" ->
                            sheetRow.createCell(col).setCellValue(if (row.offlineStyle) "是" else "否")
                        "exclusive" ->
                            sheetRow.createCell(col).setCellValue(row.exclusive?.platform ?: "")
                        "reserved1" ->
                            sheetRow.createCell(col).setCellValue(reserved.getOrNull(0)?.platform ?: "")
                        "reserved2" ->
                            sheetRow.createCell(col).setCellValue(reserved.getOrNull(1)?.platform ?: "")
                        "salesTier" ->
                            sheetRow.createCell(col).setCellValue(row.salesTier?.tierName ?: "")
                        "salesTierTags" ->
                            sheetRow.createCell(col)
                                .setCellValue(row.salesTier?.tags?.joinToString("/") ?: "")
                        "tag1" -> sheetRow.createCell(col).setCellValue(tags.getOrNull(0) ?: "")
                        "tag2" -> sheetRow.createCell(col).setCellValue(tags.getOrNull(1) ?: "")
                        "tag3" -> sheetRow.createCell(col).setCellValue(tags.getOrNull(2) ?: "")
                        "marketMin" -> priceCell(col, true, skus.map { it.marketPrice })
                        "marketMax" -> priceCell(col, false, skus.map { it.marketPrice })
                        "saleMin" -> priceCell(col, true, skus.map { it.salePrice })
                        "saleMax" -> priceCell(col, false, skus.map { it.salePrice })
                        "costMin" -> priceCell(col, true, skus.map { it.costPrice })
                        "costMax" -> priceCell(col, false, skus.map { it.costPrice })
                        "floorMin" -> priceCell(col, true, skus.map { it.floorPrice })
                        "floorMax" -> priceCell(col, false, skus.map { it.floorPrice })
                        "stockTotal" ->
                            sheetRow.createCell(col).setCellValue(
                                (if (skus.isEmpty()) row.availableStock
                                else skus.sumOf { it.stock }).toDouble()
                            )
                        "cloudStock" ->
                            sheetRow.createCell(col)
                                .setCellValue(skus.sumOf { it.cloudStock }.toDouble())
                        "boxMainStock" ->
                            sheetRow.createCell(col)
                                .setCellValue(skus.sumOf { it.boxMainStock }.toDouble())
                        "boxPurchaseStock" ->
                            sheetRow.createCell(col)
                                .setCellValue(skus.sumOf { it.boxPurchaseStock }.toDouble())
                        "replenishable" ->
                            sheetRow.createCell(col)
                                .setCellValue(if (product.replenishable) "可补" else "不可补")
                        "leadTime" ->
                            sheetRow.createCell(col)
                                .setCellValue(product.leadTimeDays.toDouble())
                        "moq" ->
                            sheetRow.createCell(col)
                                .setCellValue(product.replenishMoq.toDouble())
                        "skuStatus" ->
                            sheetRow.createCell(col).setCellValue(
                                if (row.skuStatus == 1) "上架"
                                else if (row.skuStatus == 2) "部分上架"
                                else "下架"
                            )
                        "aikucun" ->
                            sheetRow.createCell(col)
                                .setCellValue(if (row.aikucunUploaded) "是" else "否")
                        "sales7d" ->
                            sheetRow.createCell(col)
                                .setCellValue(row.sales.quantity7d.toDouble())
                        "sales30d" ->
                            sheetRow.createCell(col)
                                .setCellValue(row.sales.quantity30d.toDouble())
                        "createTime" ->
                            sheetRow.createCell(col)
                                .setCellValue(product.createTime?.format(DATE_TIME) ?: "")
                        "updateTime" ->
                            sheetRow.createCell(col)
                                .setCellValue(product.updateTime?.format(DATE_TIME) ?: "")
                    }
                }

                // 正文统一样式：自动换行 + 垂直居中（价格列在 priceStyle 内已设置）
                columns.forEachIndexed { col, field ->
                    val cell = sheetRow.getCell(col) ?: sheetRow.createCell(col)
                    if (field.key !in PRICE_KEYS) cell.cellStyle = bodyStyle
                }

                // 图片：等比放入 950×1200 比例画布（白底居中，不变形），转 JPEG 后锚定到主图单元格
                if (anchor != null) {
                    imagesByOsn[product.osn]?.let { bytes ->
                        val scaled = runCatching { scaleToJpeg(bytes, IMAGE_CANVAS_WIDTH, IMAGE_CANVAS_HEIGHT) }.getOrNull()
                        if (scaled != null) {
                            val pictureIdx = workbook.addPicture(scaled, Workbook.PICTURE_TYPE_JPEG)
                            drawing.createPicture(anchor, pictureIdx)
                        }
                    }
                }
            }

            columns.forEachIndexed { index, field ->
                val widthChars: Double =
                    if (field.key == "image" && hasImage) IMAGE_COLUMN_WIDTH else field.width.toDouble()
                sheet.setColumnWidth(index, (widthChars * 256).toInt())
            }
            sheet.createFreezePane(if (hasImage) 1 else 0, 1)
            sheet.setAutoFilter(CellRangeAddress(0, 0, 0, columns.lastIndex))

            val out = ByteArrayOutputStream()
            workbook.write(out)
            return out.toByteArray()
        } finally {
            workbook.close()
        }
    }

    /** 货盘表一行：款内某个货号（颜色）及其 SKU */
    private data class OfferingUnit(
        val row: ProductListVO,
        val msn: String,
        val color: String,
        val skus: List<ProductSkuPriceVO>
    )

    /**
     * 把一个款拆成「货号 + 颜色」行：一个货号对应一个颜色。
     * 没有 SKU 的款回退为单行，货号取商品上的默认货号。
     */
    private fun offeringUnits(row: ProductListVO): List<OfferingUnit> {
        val skus = row.skuPrices
        if (skus.isEmpty()) {
            return listOf(OfferingUnit(row, row.product.msn ?: "", "", emptyList()))
        }
        val grouped = LinkedHashMap<Pair<String, String>, MutableList<ProductSkuPriceVO>>()
        skus.forEach { sku ->
            val key = sku.msn?.trim().orEmpty() to sku.color.trim()
            grouped.getOrPut(key) { mutableListOf() }.add(sku)
        }
        return grouped.map { (key, list) ->
            OfferingUnit(row, key.first, key.second, list)
        }
    }

    /**
     * 各款原始列表图字节（950×1200 竖版原图）。
     * 优先级：列表图 → 主图 → 透明图 → 其余兜底；某张读取失败（远程 404、本地 key 缺失）继续试下一张，
     * 全部失败则该款不插图。远程 http(s) 直接下载，本地 key 走存储。
     */
    private fun loadListImages(osns: List<String>): Map<String, ByteArray> {
        if (osns.isEmpty()) return emptyMap()
        val images = productImageMapper.selectList(
            QueryWrapper<ProductImageEntity>().`in`("osn", osns)
        )
        val candidates = images.asSequence()
            .filter { it.url.isNotBlank() }
            .groupBy { it.osn }
            .mapValues { (_, list) ->
                list.sortedWith(compareBy({ imageRank(it.imageType) }, { it.position }, { it.id ?: 0L }))
                    .map { it.url.trim() }
                    .distinct()
            }
            .filterValues { it.isNotEmpty() }
        if (candidates.isEmpty()) return emptyMap()

        val executor = Executors.newFixedThreadPool(IMAGE_DOWNLOAD_THREADS)
        return try {
            val tasks = candidates.map { (osn, urls) ->
                osn to executor.submit<ByteArray?> {
                    urls.firstNotNullOfOrNull { url -> readImageBytes(url) }
                }
            }
            tasks.mapNotNull { (osn, future) ->
                runCatching { future.get(IMAGE_DOWNLOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS) }
                    .getOrNull()
                    ?.let { osn to it }
            }.toMap()
        } finally {
            executor.shutdownNow()
        }
    }

    /** 950×1200 原始列表图优先，主图次之，其余类型兜底 */
    private fun imageRank(type: ImageType): Int = when (type) {
        ImageType.LIST -> 0
        ImageType.MAIN -> 1
        ImageType.TRANSPARENT -> 2
        else -> 3
    }

    /** 远程 http(s) 地址走下载，其余按本地存储 key 读取 */
    private fun readImageBytes(url: String): ByteArray? = try {
        if (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) {
            val request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("User-Agent", "Mozilla/5.0")
                .GET()
                .build()
            val response = imageHttp.send(request, HttpResponse.BodyHandlers.ofByteArray())
            if (response.statusCode() == 200) response.body() else null
        } else {
            fileStorageService.open(fileStorageService.normalizeKey(url)).use { it.readBytes() }
        }
    } catch (e: Exception) {
        if (url.startsWith("http", ignoreCase = true)) log.warn("下载商品图片失败 url={}: {}", url, e.message)
        null
    }

    /**
     * 按 950×1200 比例裁剪铺满画布（cover：等比放大到刚好覆盖，居中裁掉多余部分），编码为 JPEG。
     * 画布像素取 380×480（为 950×1200 的 0.4 倍，比例严格一致），既不白边也不变形。
     */
    private fun scaleToJpeg(bytes: ByteArray, canvasWidth: Int, canvasHeight: Int): ByteArray? {
        val source = runCatching { ImageIO.read(ByteArrayInputStream(bytes)) }.getOrNull() ?: return null
        val canvas = BufferedImage(canvasWidth, canvasHeight, BufferedImage.TYPE_INT_RGB)
        val graphics = canvas.createGraphics()
        try {
            graphics.setRenderingHint(
                RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR
            )
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            graphics.color = Color.WHITE
            graphics.fillRect(0, 0, canvasWidth, canvasHeight)
            val scale = maxOf(
                canvasWidth.toDouble() / source.width,
                canvasHeight.toDouble() / source.height
            )
            val width = (source.width * scale).toInt().coerceAtLeast(canvasWidth)
            val height = (source.height * scale).toInt().coerceAtLeast(canvasHeight)
            graphics.drawImage(
                source,
                (canvasWidth - width) / 2,
                (canvasHeight - height) / 2,
                width,
                height,
                null
            )
        } finally {
            graphics.dispose()
        }
        return encodeImage(canvas, "jpg")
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

    private fun createHeaderStyle(workbook: Workbook): CellStyle {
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
        private const val IMAGE_DOWNLOAD_THREADS = 6
        private const val IMAGE_DOWNLOAD_TIMEOUT_SECONDS = 20L

        /** 主图画布：950×1200 比例（内嵌 380×480） */
        private const val IMAGE_CANVAS_WIDTH = 380
        private const val IMAGE_CANVAS_HEIGHT = 480

        /** 勾选主图时的行高（磅），配 13.76 字符列宽使单元格约 3:4 */
        private const val OFFERING_IMAGE_ROW_HEIGHT = 96f

        /** 勾选主图时主图列宽（字符） */
        private const val IMAGE_COLUMN_WIDTH = 13.76

        /** 金额列，使用带千分位的数字格式 */
        private val PRICE_KEYS = setOf(
            "marketMin", "marketMax", "saleMin", "saleMax",
            "costMin", "costMax", "floorMin", "floorMax"
        )
    }
}
