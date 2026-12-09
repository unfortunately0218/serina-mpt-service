package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.product.dao.ProductMapper
import com.soofashion.mpts.module.product.dao.ProductSkuMapper
import com.soofashion.mpts.module.product.dto.ImportResult
import com.soofashion.mpts.module.product.dto.ProductImportOptions
import com.soofashion.mpts.module.product.dto.ProductPriceTemplateFile
import com.soofashion.mpts.module.product.entity.ProductEntity
import com.soofashion.mpts.module.product.entity.ProductSkuEntity
import com.soofashion.mpts.module.system.service.SysConfigService
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.HorizontalAlignment
import org.apache.poi.ss.usermodel.IndexedColors
import org.apache.poi.ss.usermodel.VerticalAlignment
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 商品资料导入服务（唯品会"常态商品运营-导出尺码"Excel）
 *
 * Excel 为尺码级数据：每行一个 SKU（颜色+尺码），同一款号（osn）多行；
 * 导入时按款号聚合为商品（product），每行落为一条 SKU（product_sku）。
 * 校验全部通过才写入；已存在的商品/SKU 按 款号/条码 upsert。
 */
@Service
class ProductImportService(
    private val productMapper: ProductMapper,
    private val productSkuMapper: ProductSkuMapper,
    private val sysConfigService: SysConfigService,
    private val productBrandService: ProductBrandService
) {

    /** 尺码状态：尺码上线 -> 启用，尺码下线 -> 停用 */
    private fun mapSkuStatus(raw: String?): Int? = when (raw?.trim()) {
        "尺码上线" -> 1
        "尺码下线" -> 0
        null, "" -> null
        else -> null // 未知值交给调用方报错
    }

    /** 商品状态：商品上线 -> 1，部分上线 -> 2，商品下线 -> 0 */
    private fun mapProductStatus(raw: String?): Int? = when (raw?.trim()) {
        "商品上线" -> 1
        "部分上线" -> 2
        "商品下线" -> 0
        null, "" -> null
        else -> null
    }

    /** 商品标签：兼容逗号/分号/顿号/斜杠分隔 */
    private fun parseTags(raw: String?): List<String> =
        raw?.split(',', '，', ';', '；', '、', '/', '|')
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?: emptyList()

    /** 是否可补货：是/否、可补/不可补、1/0 均可，留空返回 null（新建默认可补、更新保留原值） */
    private fun parseReplenishable(raw: String?): Boolean? = when (raw?.trim()?.lowercase()) {
        null, "" -> null
        "是", "可补", "可补货", "true", "1", "y", "yes" -> true
        "否", "不可补", "不可补货", "false", "0", "n", "no" -> false
        else -> null
    }

    /**
     * 商品资料导入模板：表头 + 填写说明。
     *
     * 基础资料必填，供应商、成本底价与唯品会字段均非必填；
     * 提交人没有对应功能权限时，成本底价、供应商、补货列不会出现在模板中。
     */
    fun buildImportTemplate(
        products: List<ProductEntity> = emptyList(),
        options: ProductImportOptions = ProductImportOptions()
    ): ProductPriceTemplateFile {
        val columns = visibleTemplateColumns(options)
        val headers = columns.map { it.title }
        XSSFWorkbook().use { workbook ->
            val headFont = workbook.createFont().apply {
                bold = true
                fontHeightInPoints = 10
                color = IndexedColors.WHITE.index
            }
            val headStyle = workbook.createCellStyle().apply {
                setFont(headFont)
                alignment = HorizontalAlignment.CENTER
                verticalAlignment = VerticalAlignment.CENTER
                fillForegroundColor = IndexedColors.DARK_BLUE.index
                fillPattern = FillPatternType.SOLID_FOREGROUND
            }

            val sheet = workbook.createSheet("商品资料")
            val header = sheet.createRow(0)
            header.heightInPoints = 24f
            headers.forEachIndexed { index, title ->
                header.createCell(index).apply {
                    setCellValue(title)
                    cellStyle = headStyle
                }
            }
            columns.forEachIndexed { index, column ->
                sheet.setColumnWidth(index, column.width * 256)
            }
            sheet.createFreezePane(0, 1)

            // 连带当前筛选商品：把商品按 SKU 展开预填到数据行，改完可直接再导入
            var dataRow = 1
            products.forEach { product ->
                val skus = productSkuMapper.selectList(
                    QueryWrapper<ProductSkuEntity>().eq("osn", product.osn)
                ).sortedWith(compareBy({ it.color ?: "" }, { it.size ?: "" }))
                if (skus.isEmpty()) {
                    fillTemplateRow(sheet.createRow(dataRow++), product, null, headers)
                } else {
                    skus.forEach { sku ->
                        fillTemplateRow(sheet.createRow(dataRow++), product, sku, headers)
                    }
                }
            }

            val notes = workbook.createSheet("填写说明")
            notes.createRow(0).apply {
                createCell(0).apply {
                    setCellValue("列名")
                    cellStyle = headStyle
                }
                createCell(1).apply {
                    setCellValue("是否必填")
                    cellStyle = headStyle
                }
                createCell(2).apply {
                    setCellValue("填写说明")
                    cellStyle = headStyle
                }
            }
            columns.forEachIndexed { index, column ->
                val row = notes.createRow(index + 1)
                row.createCell(0).setCellValue(column.title)
                row.createCell(1).setCellValue(column.required)
                row.createCell(2).setCellValue(column.note)
            }
            notes.setColumnWidth(0, 18 * 256)
            notes.setColumnWidth(1, 12 * 256)
            notes.setColumnWidth(2, 80 * 256)

            val out = ByteArrayOutputStream()
            workbook.write(out)
            return ProductPriceTemplateFile("商品资料导入模板.xlsx", out.toByteArray())
        }
    }

    /** 按提交人权限过滤模板列：无权限的字段列直接不下发 */
    private fun visibleTemplateColumns(options: ProductImportOptions): List<TemplateColumn> {
        val hidden = buildSet {
            if (!options.canEditPrice) addAll(listOf("含税成本", "唯品会底价"))
            if (!options.canEditSupplier) addAll(listOf("供应商", "供应商编码"))
            if (!options.canEditReplenish) addAll(listOf("是否可补", "货期(天)", "补货起订量"))
        }
        return TEMPLATE_COLUMNS.filter { it.title !in hidden }
    }

    /** 把一条商品（可选带某个 SKU）写成模板数据行，列顺序与传入表头一致 */
    private fun fillTemplateRow(
        row: org.apache.poi.ss.usermodel.Row,
        product: ProductEntity,
        sku: ProductSkuEntity?,
        headers: List<String>
    ) {
        val text = mapOf(
            "商品名称" to (product.name ?: ""),
            "款号" to (product.osn ?: ""),
            "货号" to (sku?.msn ?: product.msn ?: ""),
            "颜色" to (sku?.color ?: ""),
            "尺码" to (sku?.size ?: ""),
            "条码" to (sku?.barcode ?: ""),
            "三级品类" to (product.category ?: ""),
            "品牌SN" to (product.brandSn ?: ""),
            "商品标签" to (product.tags ?: emptyList()).joinToString(","),
            "是否可补" to if (product.replenishable) "是" else "否",
            "供应商" to (product.supplier ?: ""),
            "供应商编码" to (product.supplierCode ?: ""),
            "唯品会SPU-ID" to (product.spuId ?: ""),
            "唯品会MID" to ((sku?.productCode ?: product.productCode) ?: ""),
            "唯品会尺码ID" to (sku?.skuId ?: ""),
            "商品状态" to when (product.status) {
                0 -> "商品下线"
                2 -> "部分上线"
                else -> "商品上线"
            },
            "尺码状态" to if ((sku?.status ?: 1) == 0) "尺码下线" else "尺码上线"
        )
        val numbers = mapOf(
            "货期(天)" to (product.leadTimeDays?.toBigDecimal() ?: BigDecimal.ZERO),
            "补货起订量" to product.replenishMoq.toBigDecimal(),
            "市场价" to (sku?.marketPrice ?: BigDecimal.ZERO),
            "销售价" to (sku?.salePrice ?: BigDecimal.ZERO),
            "含税成本" to (sku?.costPrice ?: BigDecimal.ZERO),
            "唯品会底价" to (sku?.floorPrice ?: BigDecimal.ZERO)
        )
        headers.forEachIndexed { index, title ->
            val cell = row.createCell(index)
            val num = numbers[title]
            if (num != null) cell.setCellValue(num.toDouble()) else cell.setCellValue(text[title] ?: "")
        }
    }

    companion object {
        private data class TemplateColumn(
            val title: String,
            val width: Int,
            val required: String,
            val note: String
        )

        private val TEMPLATE_COLUMNS = listOf(
            TemplateColumn("商品名称", 36, "是", "同一款号以第一行的商品名称为准"),
            TemplateColumn("款号", 16, "是", "一个款号对应一个商品"),
            TemplateColumn("货号", 20, "是", "款号 + 色号，按颜色区分"),
            TemplateColumn("颜色", 12, "是", "SKU 颜色"),
            TemplateColumn("尺码", 10, "是", "SKU 尺码"),
            TemplateColumn("条码", 24, "是", "全局唯一，用于 SKU 更新匹配"),
            TemplateColumn("三级品类", 16, "否", "商品三级品类"),
            TemplateColumn("品牌SN", 12, "否", "留空时取系统配置默认品牌；必须已在品牌管理中维护"),
            TemplateColumn("商品标签", 20, "否", "多个标签用逗号、分号或顿号分隔"),
            TemplateColumn("是否可补", 10, "否", "款维度；是/否、可补/不可补、1/0。留空新建默认可补，更新保留原值"),
            TemplateColumn("货期(天)", 10, "否", "款维度；0-365 的整数。留空新建默认 10 天，更新保留原值"),
            TemplateColumn("补货起订量", 14, "否", "款维度；0-99999 的整数。留空新建默认 0，更新保留原值"),
            TemplateColumn("供应商", 24, "否", "商品基础属性，同一款号多行填写同一个供应商"),
            TemplateColumn("供应商编码", 16, "否", "商品基础属性，支持按供应商编码批量筛选"),
            TemplateColumn("市场价", 12, "否", "留空按 0 处理"),
            TemplateColumn("销售价", 12, "否", "留空按 0 处理"),
            TemplateColumn("含税成本", 12, "否", "SKU 维度；留空时保留已有值"),
            TemplateColumn("唯品会底价", 14, "否", "SKU 维度；留空时保留已有值"),
            TemplateColumn("唯品会SPU-ID", 20, "否", "款级唯品会 SPU-ID"),
            TemplateColumn("唯品会MID", 20, "否", "货号级唯品会商品 ID"),
            TemplateColumn("唯品会尺码ID", 20, "否", "SKU 级唯品会尺码 ID"),
            TemplateColumn("商品状态", 12, "否", "商品上线 / 部分上线 / 商品下线，留空默认商品上线"),
            TemplateColumn("尺码状态", 12, "否", "尺码上线 / 尺码下线，留空默认尺码上线")
        )
    }

    /**
     * 导入 Excel 商品资料
     *
     * @throws IllegalArgumentException 校验不通过（errors 在异常消息中聚合）
     */
    @Transactional
    fun importExcel(
        file: MultipartFile,
        options: ProductImportOptions = ProductImportOptions()
    ): ImportResult {
        val errors = mutableListOf<String>()
        val defaultBrandSn = sysConfigService.getValue("product.default-brand-sn").trim()
        val brandNameMap = productBrandService.snNameMap()
        val workbook = try {
            WorkbookFactory.create(file.inputStream)
        } catch (e: Exception) {
            throw IllegalArgumentException("无法解析 Excel 文件：${e.message}")
        }

        try {
            val sheet = workbook.getSheetAt(0)
            val headerRow = sheet.getRow(0)
            val headerMap = mutableMapOf<String, Int>()
            val formatter = DataFormatter()
            for ((idx, cell) in headerRow.iterator().withIndex()) {
                val name = formatter.formatCellValue(cell).trim()
                if (name.isNotBlank()) headerMap[name] = idx
            }

            // 必需列检查：唯品会字段（SPU-ID / MID / 尺码ID）与价格、状态均非必填
            val requiredHeaders = listOf("商品名称", "条码", "款号", "颜色", "尺码", "货号")
            val missing = requiredHeaders.filter { it !in headerMap }
            if (missing.isNotEmpty()) {
                return ImportResult.failure("缺少必需列：${missing.joinToString("、")}")
            }

            // ===== 第一遍：读取 + 校验 =====
            data class Row(
                val rowNum: Int,
                val productId: String?,
                val skuId: String?,
                val spuId: String?,
                val name: String,
                val barcode: String,
                val osn: String,
                val msn: String?,
                val color: String,
                val size: String,
                val category: String,
                val brandSn: String,
                val brandName: String,
                val supplier: String?,
                val supplierCode: String?,
                val productStatus: Int,
                val skuStatus: Int,
                val marketPrice: BigDecimal,
                val salePrice: BigDecimal,
                val costPrice: BigDecimal?,
                val floorPrice: BigDecimal?,
                val replenishable: Boolean?,
                val leadTimeDays: Int?,
                val replenishMoq: Int?,
                val stock: Int,
                val tags: List<String>
            )

            val rows = mutableListOf<Row>()
            val seenBarcodes = mutableSetOf<String>()
            val seenSkuIds = mutableSetOf<String>()
            val seenOsnFirstProductId = mutableMapOf<String, String>()

            for (i in 1..sheet.lastRowNum) {
                val row = sheet.getRow(i) ?: continue
                val rowNum = i + 1
                fun cell(idx: Int?): String? =
                    if (idx != null) formatter.formatCellValue(row.getCell(idx)).trim().ifEmpty { null } else null

                val productId = cell(headerMap["商品ID"]) ?: cell(headerMap["唯品会MID"])
                val skuId = cell(headerMap["尺码ID"]) ?: cell(headerMap["唯品会尺码ID"])
                val spuId = cell(headerMap["P_SPU"]) ?: cell(headerMap["V_SPU"])
                    ?: cell(headerMap["唯品会SPU-ID"])
                val name = cell(headerMap["商品名称"])
                val barcode = cell(headerMap["条码"])
                val osn = cell(headerMap["款号"])
                val msn = cell(headerMap["货号"])
                val color = cell(headerMap["颜色"])
                val size = cell(headerMap["尺码"])

                if (productId == null && name == null && barcode == null && osn == null && color == null && size == null) {
                    continue // 空行
                }
                if (name == null) errors += "第${rowNum}行：商品名称为空"
                if (osn == null) errors += "第${rowNum}行：款号为空"
                if (barcode == null) errors += "第${rowNum}行：条码为空"
                if (color == null) errors += "第${rowNum}行：颜色为空"
                if (size == null) errors += "第${rowNum}行：尺码为空"
                if (name == null || osn == null || barcode == null || color == null || size == null) continue

                if (!seenBarcodes.add(barcode)) errors += "第${rowNum}行：条码重复：$barcode"
                if (skuId != null && !seenSkuIds.add(skuId)) {
                    errors += "第${rowNum}行：尺码ID重复：$skuId"
                }
                if (productId != null) seenOsnFirstProductId.putIfAbsent(osn, productId)

                val rawProductStatus = cell(headerMap["商品状态"]) ?: "商品上线"
                val rawSkuStatus = cell(headerMap["尺码状态"]) ?: "尺码上线"
                val productStatus = mapProductStatus(rawProductStatus)
                val skuStatus = mapSkuStatus(rawSkuStatus)
                if (productStatus == null) errors += "第${rowNum}行：商品状态无法识别：$rawProductStatus"
                if (skuStatus == null) errors += "第${rowNum}行：尺码状态无法识别：$rawSkuStatus"

                val marketPrice = cell(headerMap["市场价"])?.toBigDecimalOrNull() ?: BigDecimal.ZERO
                val salePrice = (cell(headerMap["唯品价"]) ?: cell(headerMap["销售价"]))
                    ?.toBigDecimalOrNull() ?: BigDecimal.ZERO
                if (marketPrice < BigDecimal.ZERO) errors += "第${rowNum}行：市场价不能为负"
                if (salePrice < BigDecimal.ZERO) errors += "第${rowNum}行：唯品价不能为负"
                val costPrice = if (options.canEditPrice) {
                    cell(headerMap["含税成本"])?.toBigDecimalOrNull()
                } else null
                val floorPrice = if (options.canEditPrice) {
                    cell(headerMap["唯品会底价"])?.toBigDecimalOrNull()
                } else null
                if (costPrice != null && costPrice < BigDecimal.ZERO) {
                    errors += "第${rowNum}行：含税成本不能为负"
                }
                if (floorPrice != null && floorPrice < BigDecimal.ZERO) {
                    errors += "第${rowNum}行：唯品会底价不能为负"
                }
                val stock = cell(headerMap["可售库存"])?.toIntOrNull() ?: 0
                if (stock < 0) errors += "第${rowNum}行：库存不能为负"

                val rawReplenishable = if (options.canEditReplenish) {
                    cell(headerMap["是否可补"])
                } else null
                val replenishable = parseReplenishable(rawReplenishable)
                if (!rawReplenishable.isNullOrBlank() && replenishable == null) {
                    errors += "第${rowNum}行：是否可补无法识别：$rawReplenishable"
                }
                val rawLeadTime = if (options.canEditReplenish) {
                    cell(headerMap["货期(天)"]) ?: cell(headerMap["货期"])
                } else null
                val leadTimeDays = rawLeadTime?.toIntOrNull()
                if (!rawLeadTime.isNullOrBlank() && leadTimeDays == null) {
                    errors += "第${rowNum}行：货期必须为整数：$rawLeadTime"
                }
                if (leadTimeDays != null && (leadTimeDays < 0 || leadTimeDays > 365)) {
                    errors += "第${rowNum}行：货期需在 0-365 天之间"
                }
                val rawMoq = if (options.canEditReplenish) {
                    cell(headerMap["补货起订量"]) ?: cell(headerMap["起订量"])
                } else null
                val replenishMoq = rawMoq?.toIntOrNull()
                if (!rawMoq.isNullOrBlank() && replenishMoq == null) {
                    errors += "第${rowNum}行：补货起订量必须为整数：$rawMoq"
                }
                if (replenishMoq != null && (replenishMoq < 0 || replenishMoq > 99999)) {
                    errors += "第${rowNum}行：补货起订量需在 0-99999 之间"
                }

                // 品牌名称以品牌档案为准，Excel 中的名称不再采信
                val brandSn = (cell(headerMap["品牌SN"]) ?: defaultBrandSn).trim()
                val brandName = brandNameMap[brandSn]
                if (brandSn.isBlank()) {
                    errors += "第${rowNum}行：品牌SN为空，请先在品牌管理中维护品牌"
                } else if (brandName == null) {
                    errors += "第${rowNum}行：品牌SN未在品牌管理中维护：$brandSn"
                }

                rows += Row(
                    rowNum = rowNum,
                    productId = productId,
                    skuId = skuId,
                    spuId = spuId,
                    name = name,
                    barcode = barcode,
                    osn = osn,
                    msn = msn,
                    color = color,
                    size = size,
                    category = cell(headerMap["三级品类"]) ?: "",
                    brandSn = brandSn,
                    brandName = brandName ?: "",
                    supplier = if (options.canEditSupplier) cell(headerMap["供应商"]) else null,
                    supplierCode = if (options.canEditSupplier) cell(headerMap["供应商编码"]) else null,
                    productStatus = productStatus ?: 1,
                    skuStatus = skuStatus ?: 1,
                    marketPrice = marketPrice,
                    salePrice = salePrice,
                    costPrice = costPrice,
                    floorPrice = floorPrice,
                    replenishable = replenishable,
                    leadTimeDays = leadTimeDays,
                    replenishMoq = replenishMoq,
                    stock = stock,
                    tags = parseTags(cell(headerMap["商品标签"]))
                )
            }

            if (rows.isEmpty() && errors.isEmpty()) {
                return ImportResult.failure("Excel 中没有数据行")
            }
            if (errors.isNotEmpty()) {
                return ImportResult.failure(errors)
            }

            // ===== 第二遍：upsert 商品与 SKU =====
            var createdProducts = 0
            var updatedProducts = 0
            var createdSkus = 0
            var updatedSkus = 0

            // 按款号分组：一组 = 一个商品
            rows.groupBy { it.osn }.forEach { (osn, groupRows) ->
                val first = groupRows.first()
                val groupSpuId = groupRows.firstNotNullOfOrNull { it.spuId }
                val groupSupplier = groupRows.firstNotNullOfOrNull { it.supplier }
                val groupSupplierCode = groupRows.firstNotNullOfOrNull { it.supplierCode }
                val groupReplenishable = groupRows.firstNotNullOfOrNull { it.replenishable }
                val groupLeadTime = groupRows.firstNotNullOfOrNull { it.leadTimeDays }
                val groupMoq = groupRows.firstNotNullOfOrNull { it.replenishMoq }
                val existProduct = productMapper.selectOne(
                    QueryWrapper<ProductEntity>().eq("osn", osn)
                )
                if (existProduct == null) {
                    productMapper.insert(
                        ProductEntity(
                            productCode = seenOsnFirstProductId[osn] ?: groupSpuId ?: osn,
                            spuId = groupSpuId,
                            name = first.name,
                            osn = osn,
                            msn = first.msn,
                            category = first.category,
                            brandSn = first.brandSn,
                            brandName = first.brandName,
                            supplier = groupSupplier ?: "",
                            supplierCode = groupSupplierCode ?: "",
                            marketPrice = first.marketPrice,
                            salePrice = first.salePrice,
                            status = first.productStatus,
                            seasons = "",
                            tags = first.tags,
                            replenishable = groupReplenishable ?: true,
                            leadTimeDays = groupLeadTime ?: 10,
                            replenishMoq = groupMoq ?: 0,
                            createTime = LocalDateTime.now(),
                            creator = "import"
                        )
                    )
                    createdProducts++
                } else {
                    val patch = existProduct.copy(
                        spuId = groupSpuId ?: existProduct.spuId,
                        name = first.name,
                        msn = first.msn,
                        category = first.category,
                        brandSn = first.brandSn,
                        brandName = first.brandName,
                        supplier = groupSupplier ?: existProduct.supplier,
                        supplierCode = groupSupplierCode ?: existProduct.supplierCode,
                        marketPrice = first.marketPrice,
                        salePrice = first.salePrice,
                        status = first.productStatus,
                        tags = first.tags,
                        replenishable = groupReplenishable ?: existProduct.replenishable,
                        leadTimeDays = groupLeadTime ?: existProduct.leadTimeDays,
                        replenishMoq = groupMoq ?: existProduct.replenishMoq,
                        creator = "import"
                    )
                    patch.id = existProduct.id
                    productMapper.updateById(patch)
                    updatedProducts++
                }

                // 每行一个 SKU（按条码 upsert）
                groupRows.forEach { r ->
                    val existSku = productSkuMapper.selectOne(
                        QueryWrapper<ProductSkuEntity>().eq("barcode", r.barcode)
                    )
                    if (existSku == null) {
                        productSkuMapper.insert(
                            ProductSkuEntity(
                                osn = osn,
                                msn = r.msn,
                                productCode = r.productId,
                                skuId = r.skuId,
                                barcode = r.barcode,
                                color = r.color,
                                size = r.size,
                                marketPrice = r.marketPrice,
                                salePrice = r.salePrice,
                                costPrice = r.costPrice,
                                floorPrice = r.floorPrice,
                                stock = r.stock,
                                status = r.skuStatus,
                                replenishable = r.replenishable ?: true,
                                createTime = LocalDateTime.now(),
                                creator = "import"
                            )
                        )
                        createdSkus++
                    } else {
                        val patch = existSku.copy(
                            osn = osn,
                            msn = r.msn,
                            productCode = r.productId ?: existSku.productCode,
                            skuId = r.skuId ?: existSku.skuId,
                            color = r.color,
                            size = r.size,
                            marketPrice = r.marketPrice,
                            salePrice = r.salePrice,
                            costPrice = r.costPrice ?: existSku.costPrice,
                            floorPrice = r.floorPrice ?: existSku.floorPrice,
                            stock = r.stock,
                            status = r.skuStatus,
                            replenishable = r.replenishable ?: existSku.replenishable,
                            creator = "import"
                        )
                        patch.id = existSku.id
                        productSkuMapper.updateById(patch)
                        updatedSkus++
                    }
                }
            }

            return ImportResult(
                success = true,
                message = "导入完成：商品 ${createdProducts + updatedProducts} 个（新增 $createdProducts / 更新 $updatedProducts），" +
                    "SKU ${createdSkus + updatedSkus} 条（新增 $createdSkus / 更新 $updatedSkus）",
                createdProducts = createdProducts,
                updatedProducts = updatedProducts,
                createdSkus = createdSkus,
                updatedSkus = updatedSkus
            )
        } finally {
            workbook.close()
        }
    }
}
