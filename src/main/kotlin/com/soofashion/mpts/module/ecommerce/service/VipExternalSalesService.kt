package com.soofashion.mpts.module.ecommerce.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.ecommerce.dao.VipExternalSalesMapper
import com.soofashion.mpts.module.compass.service.CompassSummaryService
import com.soofashion.mpts.module.ecommerce.dto.EcommerceImportResult
import com.soofashion.mpts.module.ecommerce.dto.VipExternalDailyRow
import com.soofashion.mpts.module.ecommerce.dto.VipExternalChannelDailyRow
import com.soofashion.mpts.module.ecommerce.dto.VipExternalOverview
import com.soofashion.mpts.module.ecommerce.dto.VipExternalRejectMsnRow
import com.soofashion.mpts.module.ecommerce.dto.VipExternalSalesDetailRow
import com.soofashion.mpts.module.ecommerce.entity.VipExternalSalesEntity
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * 唯品会站外销售明细（第三方货号粒度）。
 *
 * - 明细独立存 vip_external_sales_detail，按「日期 + 渠道 + 商品ID」幂等 upsert；
 * - 导入不做跨天合并，保留每天快照；
 * - 汇总口径供电商日报表、首页看板、平台时间轴和罗盘分析引用。
 */
@Service
class VipExternalSalesService(
    private val mapper: VipExternalSalesMapper,
    private val summaryService: CompassSummaryService
) {

    private val batchSize = 100
    private val dateStamp = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")

    companion object {
        /** 站外销售并入唯品主仓，不再作为独立仓库展示 */
        const val WAREHOUSE_NAME = "主仓"
    }

    @Transactional
    fun importExcel(file: MultipartFile, importedBy: Long? = null): EcommerceImportResult {
        val formatter = DataFormatter()
        val errors = mutableListOf<String>()
        val merged = linkedMapOf<String, VipExternalSalesEntity>()
        var skipped = 0

        WorkbookFactory.create(file.inputStream).use { workbook ->
            val sheet = (0 until workbook.numberOfSheets)
                .map { workbook.getSheetAt(it) }
                .firstOrNull { EcommerceExcelSupport.findHeaderRow(it, formatter, "商品ID") >= 0 }
                ?: return EcommerceImportResult.failure("未找到包含「商品ID」的工作表")

            val headerIdx = EcommerceExcelSupport.findHeaderRow(sheet, formatter, "商品ID")
            val headerMap = EcommerceExcelSupport.headerNames(sheet.getRow(headerIdx), formatter)
            val required = listOf("商品ID", "货号", "日期", "渠道名称", "销售额", "销售量")
            val missing = required.filter { it !in headerMap }
            if (missing.isNotEmpty()) {
                return EcommerceImportResult.failure("缺少必需列：${missing.joinToString("、")}")
            }

            fun idx(name: String): Int? = headerMap[name]

            for (r in headerIdx + 1..sheet.lastRowNum) {
                val row = sheet.getRow(r)
                if (EcommerceExcelSupport.rowIsBlank(row, formatter)) {
                    skipped++
                    continue
                }
                val rowNo = r + 1
                val statDate = EcommerceExcelSupport.dateValue(row.getCell(idx("日期") ?: 0), formatter)
                if (statDate == null) {
                    errors += "第${rowNo}行：日期无法识别"
                    continue
                }
                val productId = EcommerceExcelSupport.cellText(row.getCell(idx("商品ID") ?: 0), formatter)
                val msn = EcommerceExcelSupport.cellText(row.getCell(idx("货号") ?: 0), formatter)
                val channel = EcommerceExcelSupport.cellText(row.getCell(idx("渠道名称") ?: 0), formatter)
                if (productId.isNullOrBlank() || msn.isNullOrBlank() || channel.isNullOrBlank()) {
                    errors += "第${rowNo}行：商品ID / 货号 / 渠道名称不能为空"
                    continue
                }

                val key = "$statDate|$channel|$productId"
                val base = VipExternalSalesEntity(
                    rowKey = key,
                    statDate = statDate,
                    channelName = channel,
                    productId = productId,
                    msn = msn,
                    productName = text(row, idx("商品名称"), formatter),
                    categoryId = text(row, idx("三级分类Id"), formatter),
                    categoryName = text(row, idx("三级分类名称"), formatter),
                    salesAmount = amount(row, idx("销售额"), formatter),
                    salesQty = count(row, idx("销售量"), formatter),
                    customerCount = count(row, idx("客户数"), formatter),
                    netSalesAmount = amount(row, idx("销售额(不含拒退)"), formatter),
                    netSalesQty = count(row, idx("销售量(不含拒退)"), formatter),
                    returnQty = count(row, idx("退货件数"), formatter),
                    rejectQty = count(row, idx("拒收件数"), formatter),
                    rejectReturnQty = count(row, idx("拒退件数"), formatter),
                    returnAmount = amount(row, idx("退货金额"), formatter),
                    rejectAmount = amount(row, idx("拒收金额"), formatter),
                    rejectReturnAmount = amount(row, idx("拒退金额"), formatter),
                    returnRate = decimal(row, idx("退货率(退货件数/销售量)"), formatter),
                    rejectRate = decimal(row, idx("拒收率(拒收件数/销售量)"), formatter),
                    rejectReturnRate = decimal(row, idx("拒退率"), formatter),
                    productLink = text(row, idx("商品链接"), formatter),
                    batchNo = "vip-ext-${LocalDateTime.now().format(dateStamp)}",
                    importedAt = LocalDateTime.now(),
                    importedBy = importedBy
                )
                val existing = merged[key]
                merged[key] = if (existing == null) base else base.copy(
                    salesAmount = existing.salesAmount + base.salesAmount,
                    salesQty = existing.salesQty + base.salesQty,
                    customerCount = existing.customerCount + base.customerCount,
                    netSalesAmount = existing.netSalesAmount + base.netSalesAmount,
                    netSalesQty = existing.netSalesQty + base.netSalesQty,
                    returnQty = existing.returnQty + base.returnQty,
                    rejectQty = existing.rejectQty + base.rejectQty,
                    rejectReturnQty = existing.rejectReturnQty + base.rejectReturnQty,
                    returnAmount = existing.returnAmount + base.returnAmount,
                    rejectAmount = existing.rejectAmount + base.rejectAmount,
                    rejectReturnAmount = existing.rejectReturnAmount + base.rejectReturnAmount
                )
            }
        }

        if (merged.isEmpty() && errors.isEmpty()) {
            return EcommerceImportResult.failure("Excel 中没有数据行")
        }
        if (errors.isNotEmpty()) {
            return EcommerceImportResult(
                success = false,
                message = "导入失败：${errors.size} 行数据有误，未写入",
                totalRows = merged.size,
                skipped = skipped,
                errors = errors.take(100)
            )
        }

        val entities = merged.values.toList()
        val minDate = entities.minOf { it.statDate }
        val maxDate = entities.maxOf { it.statDate }
        val existingKeys = mapper.selectRowKeysBetween(minDate, maxDate).toSet()
        val updated = entities.count { it.rowKey in existingKeys }
        val inserted = entities.size - updated

        entities.chunked(batchSize).forEach { mapper.batchUpsert(it) }

        // 站外数据参与罗盘预聚合，导入后异步重建汇总（失败不影响明细落库）
        summaryService.rebuildAsync()

        return EcommerceImportResult(
            success = true,
            message = "导入完成：共 ${entities.size} 行，新增 $inserted 行，更新 $updated 行，跳过空行 $skipped",
            totalRows = entities.size,
            inserted = inserted,
            updated = updated,
            skipped = skipped
        )
    }

    private fun text(
        row: org.apache.poi.ss.usermodel.Row,
        index: Int?,
        formatter: DataFormatter
    ): String? {
        if (index == null || index < 0) return null
        return EcommerceExcelSupport.cellText(row.getCell(index), formatter)
    }

    private fun amount(
        row: org.apache.poi.ss.usermodel.Row,
        index: Int?,
        formatter: DataFormatter
    ): BigDecimal {
        if (index == null || index < 0) return BigDecimal.ZERO
        return EcommerceExcelSupport.decimalValue(row.getCell(index), formatter) ?: BigDecimal.ZERO
    }

    private fun decimal(
        row: org.apache.poi.ss.usermodel.Row,
        index: Int?,
        formatter: DataFormatter
    ): BigDecimal? {
        if (index == null || index < 0) return null
        return EcommerceExcelSupport.decimalValue(row.getCell(index), formatter)
    }

    private fun count(
        row: org.apache.poi.ss.usermodel.Row,
        index: Int?,
        formatter: DataFormatter
    ): Long {
        if (index == null || index < 0) return 0
        return EcommerceExcelSupport.decimalValue(row.getCell(index), formatter)?.toLong() ?: 0
    }

    // ---------------- 汇总查询 ----------------

    fun dailyTotals(startDate: LocalDate, endDate: LocalDate): List<VipExternalDailyRow> =
        mapper.selectDailyTotals(startDate, endDate).filter { it.statDate != null }

    fun dailyTotalsIn(startDate: LocalDate, endDate: LocalDate): Map<LocalDate, VipExternalDailyRow> =
        dailyTotals(startDate, endDate).associateBy { it.statDate!! }

    fun totalAmount(startDate: LocalDate, endDate: LocalDate): BigDecimal =
        dailyTotals(startDate, endDate).fold(BigDecimal.ZERO) { acc, row -> acc + row.salesAmount }

    fun totalQty(startDate: LocalDate, endDate: LocalDate): Long =
        dailyTotals(startDate, endDate).sumOf { it.salesQty }

    fun recentStatDates(limit: Int): List<LocalDate> = mapper.selectRecentStatDates(limit.coerceAtLeast(1))

    fun rejectMsns(startDate: LocalDate, endDate: LocalDate, limit: Int = 50): List<VipExternalRejectMsnRow> =
        mapper.selectRejectMsns(startDate, endDate, limit.coerceIn(1, 200))

    fun previousStatDate(date: LocalDate): LocalDate? = mapper.selectPreviousStatDate(date)

    fun maxImportedAt(): LocalDateTime? = mapper.selectMaxImportedAt()

    fun earliestDate(): LocalDate? = mapper.selectMinStatDate()

    fun latestDate(): LocalDate? = mapper.selectMaxStatDate()

    /** 渠道筛选下拉 */
    fun channels(): List<String> = mapper.selectChannelNames()

    /** 渠道按日销售趋势 */
    fun channelDaily(startDate: LocalDate, endDate: LocalDate): List<VipExternalChannelDailyRow> =
        mapper.selectChannelDaily(startDate, endDate)

    fun overview(startDate: LocalDate, endDate: LocalDate, topLimit: Int = 20): VipExternalOverview {
        val daily = dailyTotals(startDate, endDate)
        val channels = mapper.selectChannelTotals(startDate, endDate)
        val topMsns = mapper.selectTopMsns(startDate, endDate, topLimit.coerceIn(1, 200))
        val categories = mapper.selectCategoryTotals(startDate, endDate, 30)
        return VipExternalOverview(
            startDate = startDate,
            endDate = endDate,
            importedAt = mapper.selectMaxImportedAt(),
            totalAmount = daily.fold(BigDecimal.ZERO) { acc, row -> acc + row.salesAmount },
            totalQty = daily.sumOf { it.salesQty },
            totalCustomers = daily.sumOf { it.customerCount },
            channels = channels,
            daily = daily,
            topMsns = topMsns,
            categories = categories
        )
    }

    /** 明细分页：按天保留的第三方货号粒度数据 */
    fun page(
        pageNum: Long,
        pageSize: Long,
        startDate: LocalDate? = null,
        endDate: LocalDate? = null,
        channelName: String? = null,
        keyword: String? = null
    ): Page<VipExternalSalesDetailRow> {
        val wrapper = QueryWrapper<VipExternalSalesEntity>()
            .ge(startDate != null, "stat_date", startDate)
            .le(endDate != null, "stat_date", endDate)
            .eq(
                !channelName.isNullOrBlank(),
                "channel_name",
                channelName?.trim()
            )
            .orderByDesc("stat_date")
            .orderByAsc("channel_name")
            .orderByAsc("msn")

        if (!keyword.isNullOrBlank()) {
            val value = "%${keyword.trim()}%"
            wrapper.apply("(msn LIKE {0} OR product_id LIKE {0} OR product_name LIKE {0})", value)
        }

        val entityPage = mapper.selectPage(
            Page<VipExternalSalesEntity>(
                pageNum.coerceAtLeast(1),
                pageSize.coerceIn(1, 200)
            ),
            wrapper
        )
        val result = Page<VipExternalSalesDetailRow>(
            entityPage.current,
            entityPage.size,
            entityPage.total
        )
        result.records = entityPage.records.map { it.toDetailRow() }
        return result
    }

    private fun VipExternalSalesEntity.toDetailRow(): VipExternalSalesDetailRow =
        VipExternalSalesDetailRow(
            id = id ?: 0,
            statDate = statDate,
            channelName = channelName,
            productId = productId,
            msn = msn,
            productName = productName,
            categoryName = categoryName,
            salesAmount = salesAmount,
            salesQty = salesQty,
            customerCount = customerCount,
            netSalesAmount = netSalesAmount,
            netSalesQty = netSalesQty,
            returnQty = returnQty,
            rejectQty = rejectQty,
            rejectReturnQty = rejectReturnQty,
            returnAmount = returnAmount,
            rejectAmount = rejectAmount,
            rejectReturnAmount = rejectReturnAmount,
            returnRate = returnRate,
            rejectRate = rejectRate,
            rejectReturnRate = rejectReturnRate,
            productLink = productLink,
            importedAt = importedAt
        )
}
