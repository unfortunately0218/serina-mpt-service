package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.product.dao.ProductMapper
import com.soofashion.mpts.module.product.dao.ProductSkuMapper
import com.soofashion.mpts.module.product.dto.ImportResult
import com.soofashion.mpts.module.product.entity.ProductEntity
import com.soofashion.mpts.module.product.entity.ProductSkuEntity
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import java.math.BigDecimal
import java.time.LocalDateTime

/**
 * 常态商品尺码信息导入（唯品会“常态商品运营-导出尺码”原始导出文件）。
 *
 * 与商品资料导入不同，这里只同步尺码维度数据，避免覆盖本地维护的商品主档：
 * - 商品：只更新唯品会 SPU-ID、商品状态、市场价、销售价；商品不存在时按文件补建；
 * - SKU：更新唯品会 MID、尺码 ID、条码、货号、颜色、尺码、市场价、销售价、尺码状态；
 * - 不修改 SKU 库存、含税成本、唯品会底价，也不修改已有商品的名称、品类、品牌、供应商与标签。
 */
@Service
class ProductSizeImportService(
    private val productMapper: ProductMapper,
    private val productSkuMapper: ProductSkuMapper
) {

    private fun mapProductStatus(raw: String?): Int? = when (raw?.trim()) {
        "商品上线" -> 1
        "部分上线" -> 2
        "商品下线" -> 0
        null, "" -> null
        else -> null
    }

    private fun mapSkuStatus(raw: String?): Int? = when (raw?.trim()) {
        "尺码上线" -> 1
        "尺码下线" -> 0
        null, "" -> null
        else -> null
    }

    private fun parseTags(raw: String?): List<String> =
        raw?.split(',', '，', ';', '；', '、', '/', '|')
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?: emptyList()

    @Transactional
    fun importExcel(file: MultipartFile): ImportResult {
        val errors = mutableListOf<String>()
        val workbook = try {
            WorkbookFactory.create(file.inputStream)
        } catch (e: Exception) {
            throw IllegalArgumentException("无法解析 Excel 文件：${e.message}")
        }

        try {
            val sheet = workbook.getSheetAt(0)
            val headerRow = sheet.getRow(0)
                ?: return ImportResult.failure("Excel 缺少表头")
            val formatter = DataFormatter()
            val headerMap = mutableMapOf<String, Int>()
            for ((idx, cell) in headerRow.iterator().withIndex()) {
                val name = formatter.formatCellValue(cell).trim()
                if (name.isNotBlank()) headerMap[name] = idx
            }

            val requiredHeaders = listOf(
                "尺码ID", "商品ID", "商品名称", "条码", "货号", "款号",
                "颜色", "尺码", "尺码状态", "商品状态"
            )
            val missing = requiredHeaders.filter { it !in headerMap }
            if (missing.isNotEmpty()) {
                return ImportResult.failure("缺少必需列：${missing.joinToString("、")}")
            }

            data class Row(
                val rowNum: Int,
                val productId: String,
                val skuId: String,
                val spuId: String?,
                val name: String,
                val barcode: String,
                val osn: String,
                val msn: String,
                val color: String,
                val size: String,
                val category: String,
                val brandSn: String,
                val brandName: String,
                val supplierCode: String?,
                val productStatus: Int?,
                val skuStatus: Int?,
                val marketPrice: BigDecimal?,
                val salePrice: BigDecimal?,
                val tags: List<String>
            )

            val rows = mutableListOf<Row>()
            val seenBarcodes = mutableSetOf<String>()
            val seenSkuIds = mutableSetOf<String>()

            for (i in 1..sheet.lastRowNum) {
                val row = sheet.getRow(i) ?: continue
                val rowNum = i + 1
                fun cell(idx: Int?): String? =
                    if (idx != null) formatter.formatCellValue(row.getCell(idx)).trim().ifEmpty { null } else null

                val productId = cell(headerMap["商品ID"])
                val skuId = cell(headerMap["尺码ID"])
                val name = cell(headerMap["商品名称"])
                val barcode = cell(headerMap["条码"])
                val osn = cell(headerMap["款号"])
                val msn = cell(headerMap["货号"])
                val color = cell(headerMap["颜色"])
                val size = cell(headerMap["尺码"])

                // 跳过尾部空行
                if (productId == null && skuId == null && name == null && barcode == null &&
                    osn == null && msn == null && color == null && size == null
                ) {
                    continue
                }

                if (productId == null) errors += "第${rowNum}行：商品ID为空"
                if (skuId == null) errors += "第${rowNum}行：尺码ID为空"
                if (name == null) errors += "第${rowNum}行：商品名称为空"
                if (barcode == null) errors += "第${rowNum}行：条码为空"
                if (osn == null) errors += "第${rowNum}行：款号为空"
                if (msn == null) errors += "第${rowNum}行：货号为空"
                if (color == null) errors += "第${rowNum}行：颜色为空"
                if (size == null) errors += "第${rowNum}行：尺码为空"
                if (productId == null || skuId == null || name == null || barcode == null ||
                    osn == null || msn == null || color == null || size == null
                ) {
                    continue
                }

                if (!seenBarcodes.add(barcode)) errors += "第${rowNum}行：条码重复：$barcode"
                if (!seenSkuIds.add(skuId)) errors += "第${rowNum}行：尺码ID重复：$skuId"

                val rawProductStatus = cell(headerMap["商品状态"])
                val rawSkuStatus = cell(headerMap["尺码状态"])
                val productStatus = mapProductStatus(rawProductStatus)
                val skuStatus = mapSkuStatus(rawSkuStatus)
                if (rawProductStatus != null && productStatus == null) {
                    errors += "第${rowNum}行：商品状态无法识别：$rawProductStatus"
                }
                if (rawSkuStatus != null && skuStatus == null) {
                    errors += "第${rowNum}行：尺码状态无法识别：$rawSkuStatus"
                }

                val marketRaw = cell(headerMap["市场价"])
                val saleRaw = cell(headerMap["唯品价"]) ?: cell(headerMap["销售价"])
                val marketPrice = marketRaw?.toBigDecimalOrNull()
                val salePrice = saleRaw?.toBigDecimalOrNull()
                if (marketRaw != null && marketPrice == null) {
                    errors += "第${rowNum}行：市场价格式错误：$marketRaw"
                }
                if (saleRaw != null && salePrice == null) {
                    errors += "第${rowNum}行：唯品价格式错误：$saleRaw"
                }
                if (marketPrice != null && marketPrice < BigDecimal.ZERO) {
                    errors += "第${rowNum}行：市场价不能为负"
                }
                if (salePrice != null && salePrice < BigDecimal.ZERO) {
                    errors += "第${rowNum}行：唯品价不能为负"
                }

                rows += Row(
                    rowNum = rowNum,
                    productId = productId,
                    skuId = skuId,
                    spuId = cell(headerMap["P_SPU"]) ?: cell(headerMap["V_SPU"]),
                    name = name,
                    barcode = barcode,
                    osn = osn,
                    msn = msn,
                    color = color,
                    size = size,
                    category = cell(headerMap["三级品类"]) ?: "",
                    brandSn = cell(headerMap["品牌SN"]) ?: "",
                    brandName = cell(headerMap["品牌名称"]) ?: "",
                    supplierCode = cell(headerMap["供应商编码"]),
                    productStatus = productStatus,
                    skuStatus = skuStatus,
                    marketPrice = marketPrice,
                    salePrice = salePrice,
                    tags = parseTags(cell(headerMap["商品标签"]))
                )
            }

            if (rows.isEmpty() && errors.isEmpty()) {
                return ImportResult.failure("Excel 中没有数据行")
            }
            if (errors.isNotEmpty()) {
                return ImportResult.failure(errors)
            }

            var createdProducts = 0
            var updatedProducts = 0
            var createdSkus = 0
            var updatedSkus = 0

            rows.groupBy { it.osn }.forEach { (osn, groupRows) ->
                val first = groupRows.first()
                val groupSpuId = groupRows.firstNotNullOfOrNull { it.spuId }
                val existProduct = productMapper.selectOne(
                    QueryWrapper<ProductEntity>().eq("osn", osn)
                )

                if (existProduct == null) {
                    productMapper.insert(
                        ProductEntity(
                            productCode = first.productId,
                            spuId = groupSpuId,
                            name = first.name,
                            osn = osn,
                            msn = first.msn,
                            category = first.category,
                            brandSn = first.brandSn,
                            brandName = first.brandName,
                            supplier = "",
                            supplierCode = first.supplierCode ?: "",
                            marketPrice = first.marketPrice ?: BigDecimal.ZERO,
                            salePrice = first.salePrice ?: BigDecimal.ZERO,
                            status = first.productStatus ?: 1,
                            seasons = "",
                            tags = first.tags,
                            createTime = LocalDateTime.now(),
                            creator = "size-import"
                        )
                    )
                    createdProducts++
                } else {
                    val patch = existProduct.copy(
                        spuId = groupSpuId ?: existProduct.spuId,
                        marketPrice = first.marketPrice ?: existProduct.marketPrice,
                        salePrice = first.salePrice ?: existProduct.salePrice,
                        status = first.productStatus ?: existProduct.status
                    )
                    patch.id = existProduct.id
                    productMapper.updateById(patch)
                    updatedProducts++
                }

                groupRows.forEach { r ->
                    val existSku = productSkuMapper.selectOne(
                        QueryWrapper<ProductSkuEntity>().eq("sku_id", r.skuId)
                    ) ?: productSkuMapper.selectOne(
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
                                marketPrice = r.marketPrice ?: BigDecimal.ZERO,
                                salePrice = r.salePrice ?: BigDecimal.ZERO,
                                costPrice = null,
                                floorPrice = null,
                                stock = 0,
                                status = r.skuStatus ?: 1,
                                createTime = LocalDateTime.now(),
                                creator = "size-import"
                            )
                        )
                        createdSkus++
                    } else {
                        val patch = existSku.copy(
                            osn = osn,
                            msn = r.msn,
                            productCode = r.productId,
                            skuId = r.skuId,
                            barcode = r.barcode,
                            color = r.color,
                            size = r.size,
                            marketPrice = r.marketPrice ?: existSku.marketPrice,
                            salePrice = r.salePrice ?: existSku.salePrice,
                            status = r.skuStatus ?: existSku.status
                        )
                        patch.id = existSku.id
                        productSkuMapper.updateById(patch)
                        updatedSkus++
                    }
                }
            }

            return ImportResult(
                success = true,
                message = "尺码信息导入完成：商品 ${createdProducts + updatedProducts} 个（新增 $createdProducts / 更新 $updatedProducts），" +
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
