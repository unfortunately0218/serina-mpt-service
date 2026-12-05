package com.soofashion.mpts.module.ecommerce.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.ecommerce.dao.TmallDailySalesMapper
import com.soofashion.mpts.module.ecommerce.dto.EcommerceImportResult
import com.soofashion.mpts.module.ecommerce.entity.TmallDailySalesEntity
import com.soofashion.mpts.module.ecommerce.entity.TmallMetricMapping
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile

/**
 * 天猫日销数据导入：以「统计日期 + 店铺名称」为唯一项 upsert，保存导出表的全部指标。
 */
@Service
class TmallDailyImportService(
    private val mapper: TmallDailySalesMapper
) {

    private val batchSize = 50

    @Transactional
    fun importExcel(file: MultipartFile): EcommerceImportResult {
        val formatter = DataFormatter()
        val errors = mutableListOf<String>()
        val entities = mutableListOf<TmallDailySalesEntity>()
        val seen = mutableSetOf<String>()
        var skipped = 0

        WorkbookFactory.create(file.inputStream).use { workbook ->
            val sheet = (0 until workbook.numberOfSheets)
                .map { workbook.getSheetAt(it) }
                .firstOrNull { EcommerceExcelSupport.findHeaderRow(it, formatter, "统计日期") >= 0 }
                ?: return EcommerceImportResult.failure("未找到包含「统计日期」的工作表")

            val headerIdx = EcommerceExcelSupport.findHeaderRow(sheet, formatter, "统计日期")
            val headerMap = EcommerceExcelSupport.headerNames(sheet.getRow(headerIdx), formatter)
            val missing = listOf("统计日期", "店铺名称").filter { it !in headerMap }
            if (missing.isNotEmpty()) {
                return EcommerceImportResult.failure("缺少必需列：${missing.joinToString("、")}")
            }

            val dateIdx = headerMap.getValue("统计日期")
            val storeIdx = headerMap.getValue("店铺名称")

            for (r in headerIdx + 1..sheet.lastRowNum) {
                val row = sheet.getRow(r)
                if (EcommerceExcelSupport.rowIsBlank(row, formatter)) {
                    skipped++
                    continue
                }
                val rowNo = r + 1
                val statDate = EcommerceExcelSupport.dateValue(row.getCell(dateIdx), formatter)
                if (statDate == null) {
                    errors += "第${rowNo}行：统计日期无法识别"
                    continue
                }
                val storeName = EcommerceExcelSupport.cellText(row.getCell(storeIdx), formatter)
                if (storeName.isNullOrBlank()) {
                    errors += "第${rowNo}行：店铺名称为空"
                    continue
                }
                val key = "$statDate|$storeName"
                if (!seen.add(key)) {
                    errors += "第${rowNo}行：统计日期+店铺名称重复（$statDate $storeName）"
                    continue
                }

                val entity = TmallDailySalesEntity(statDate = statDate, storeName = storeName)
                TmallMetricMapping.setters.forEach { (header, setter) ->
                    val col = headerMap[header] ?: return@forEach
                    setter(entity, EcommerceExcelSupport.decimalValue(row.getCell(col), formatter))
                }
                entities += entity
            }
        }

        if (entities.isEmpty() && errors.isEmpty()) {
            return EcommerceImportResult.failure("Excel 中没有数据行")
        }
        if (errors.isNotEmpty()) {
            return EcommerceImportResult(
                success = false,
                message = "导入失败：${errors.size} 行数据有误，未写入",
                totalRows = entities.size,
                skipped = skipped,
                errors = errors.take(100)
            )
        }

        val dates = entities.mapNotNull { it.statDate }
        val stores = entities.map { it.storeName }.distinct()
        val existing = if (dates.isEmpty() || stores.isEmpty()) emptySet() else mapper.selectList(
            QueryWrapper<TmallDailySalesEntity>()
                .select("stat_date", "store_name")
                .ge("stat_date", dates.min())
                .le("stat_date", dates.max())
                .`in`("store_name", stores)
        ).map { "${it.statDate}|${it.storeName}" }.toSet()

        val updated = entities.count { "${it.statDate}|${it.storeName}" in existing }
        val inserted = entities.size - updated

        entities.chunked(batchSize).forEach { mapper.batchUpsert(it) }

        return EcommerceImportResult(
            success = true,
            message = "导入完成：共 ${entities.size} 行，新增 $inserted 行，更新 $updated 行，跳过空行 $skipped",
            totalRows = entities.size,
            inserted = inserted,
            updated = updated,
            skipped = skipped
        )
    }
}
