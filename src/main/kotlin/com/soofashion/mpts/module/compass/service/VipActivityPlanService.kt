package com.soofashion.mpts.module.compass.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.compass.dao.VipActivityPlanMapper
import com.soofashion.mpts.module.compass.dto.VipActivityPlanGanttExportFile
import com.soofashion.mpts.module.compass.dto.VipActivityPlanImportResult
import com.soofashion.mpts.module.compass.dto.VipActivityPlanOptionItem
import com.soofashion.mpts.module.compass.dto.VipActivityPlanOptions
import com.soofashion.mpts.module.compass.dto.VipActivityPlanTemplateFile
import com.soofashion.mpts.module.compass.entity.VipActivityPlanEntity
import org.apache.poi.ss.usermodel.BorderStyle
import org.apache.poi.ss.usermodel.Cell
import org.apache.poi.ss.usermodel.CellType
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.DateUtil
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.HorizontalAlignment
import org.apache.poi.ss.usermodel.IndexedColors
import org.apache.poi.ss.usermodel.Row
import org.apache.poi.ss.usermodel.VerticalAlignment
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.apache.poi.ss.util.CellRangeAddress
import org.apache.poi.xssf.usermodel.XSSFCellStyle
import org.apache.poi.xssf.usermodel.XSSFColor
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * 唯品会活动计划：子计划粒度落库。
 *
 * 导入以「子计划ID」幂等：
 * - 已存在的行更新活动字段，保留用户填写的备注；
 * - 文件中未出现的记录保持原样，不做删除。
 */
@Service
class VipActivityPlanService(
    private val mapper: VipActivityPlanMapper
) {

    private val log = LoggerFactory.getLogger(VipActivityPlanService::class.java)
    private val textFormatter = DataFormatter()

    companion object {
        private const val SOURCE_IMPORT = "IMPORT"
        private const val SOURCE_MANUAL = "MANUAL"
        private val DATE_PATTERNS = listOf(
            DateTimeFormatter.ofPattern("uuuu/M/d"),
            DateTimeFormatter.ofPattern("uuuu-M-d"),
            DateTimeFormatter.ofPattern("uuuu.M.d"),
            DateTimeFormatter.ofPattern("uuuuMMdd")
        )
        private val DATETIME_PATTERNS = listOf(
            DateTimeFormatter.ofPattern("uuuu/M/d H:mm:ss"),
            DateTimeFormatter.ofPattern("uuuu/M/d H:mm"),
            DateTimeFormatter.ofPattern("uuuu-M-d H:mm:ss"),
            DateTimeFormatter.ofPattern("uuuu-M-d H:mm"),
            DateTimeFormatter.ofPattern("uuuu.M.d H:mm:ss"),
            DateTimeFormatter.ofPattern("uuuu.M.d H:mm")
        )
        private val DATETIME_TEXT_FORMAT = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
        private val TYPE_ORDER = listOf("快抢活动", "专享价", "优享降", "闪降红包", "折扣券", "品牌券")
        private val LEVEL_ORDER = listOf("特批活动", "超白金new", "白金等级", "黄金等级", "-")
        private const val GANTT_SHEET_NAME = "活动计划甘特图"
        private const val DETAIL_SHEET_NAME = "活动明细"
        private const val GANTT_TYPE_HEADER = "活动类型"
        private val IMPORT_HEADERS = listOf(
            "主计划ID", "主计划名称", "活动说明", "子计划ID", "子计划名称",
            "价格等级", "活动类型", "活动开始时间", "活动结束时间"
        )
        private val TEMPLATE_NOTES = listOf(
            "子计划ID" to "必填，重复导入时按此列更新已有记录",
            "子计划名称" to "必填",
            "活动类型" to "必填，例如：快抢活动 / 专享价 / 优享降 / 闪降红包 / 折扣券 / 品牌券",
            "价格等级" to "选填，例如：特批活动 / 超白金new / 白金等级 / 黄金等级；留空按未分级处理",
            "活动开始时间" to "必填，格式 yyyy-MM-dd HH:mm:ss，也可直接使用 Excel 日期时间单元格",
            "活动结束时间" to "必填，不得早于开始时间",
            "主计划ID / 主计划名称 / 活动说明" to "选填；合并单元格时只在首行填写，空白行自动沿用上一行",
            "导入规则" to "按子计划ID新增或更新，已填写的备注会保留，文件中未出现的记录不会被删除"
        )
        private val DETAIL_HEADERS = listOf(
            "主计划ID", "主计划名称", "活动说明", "子计划ID", "子计划名称",
            "活动类型", "活动等级", "开始时间", "结束时间", "活动天数", "备注"
        )
        private val DAY_LABEL_FORMAT = DateTimeFormatter.ofPattern("MM-dd")
        private val BAR_TIME_FORMAT = DateTimeFormatter.ofPattern("MM-dd HH:mm")
        private val LEVEL_COLORS = mapOf(
            "特批活动" to "#000000",
            "超白金new" to "#e60012",
            "白金等级" to "#3b82f6",
            "黄金等级" to "#e6a23c"
        )
        private val TYPE_COLORS = mapOf(
            "快抢活动" to "#ef4444",
            "专享价" to "#3b82f6",
            "优享降" to "#8b5cf6",
            "闪降红包" to "#f97316",
            "折扣券" to "#14b8a6",
            "品牌券" to "#eab308"
        )
    }

    fun page(
        pageNum: Long,
        pageSize: Long,
        keyword: String?,
        activityType: String?,
        priceLevel: String?,
        startDate: LocalDate?,
        endDate: LocalDate?,
        mainPlanIds: List<String>? = null,
        subPlanIds: List<String>? = null,
        status: String? = null
    ): Page<VipActivityPlanEntity> {
        val wrapper = buildWrapper(
            keyword, activityType, priceLevel, startDate, endDate, mainPlanIds, subPlanIds, status
        )
        // 强制按子计划开始时间倒序，不为主计划分组让路（同一主计划的行可能被其他计划隔开）
        wrapper.orderByDesc("start_date").orderByAsc("id")
        return mapper.selectPage(Page(pageNum, pageSize), wrapper)
    }

    fun listAll(
        keyword: String? = null,
        activityType: String? = null,
        priceLevel: String? = null,
        startDate: LocalDate? = null,
        endDate: LocalDate? = null,
        mainPlanIds: List<String>? = null,
        subPlanIds: List<String>? = null
    ): List<VipActivityPlanEntity> {
        val wrapper = buildWrapper(keyword, activityType, priceLevel, startDate, endDate, mainPlanIds, subPlanIds)
        wrapper.orderByAsc("start_date").orderByAsc("end_date").orderByAsc("id")
        return mapper.selectList(wrapper)
    }

    /** 导出甘特图：筛选口径与甘特图接口一致，日期为列、活动为彩色色块，另附活动明细 sheet */
    fun exportGantt(
        keyword: String? = null,
        activityType: String? = null,
        priceLevel: String? = null,
        startDate: LocalDate? = null,
        endDate: LocalDate? = null,
        mainPlanIds: List<String>? = null,
        subPlanIds: List<String>? = null
    ): VipActivityPlanGanttExportFile {
        val plans = listAll(keyword, activityType, priceLevel, startDate, endDate, mainPlanIds, subPlanIds)
        if (plans.isEmpty()) throw IllegalArgumentException("暂无可导出的活动")
        val content = buildGanttWorkbook(plans)
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmm"))
        return VipActivityPlanGanttExportFile(fileName = "活动计划甘特图_$stamp.xlsx", content = content)
    }

    private data class GanttRow(
        val plan: VipActivityPlanEntity,
        val startDay: LocalDate,
        val endDay: LocalDate
    )

    /** 一个活动类型：内部按泳道分组，同一泳道内的活动时间互不冲突，可共用一行 */
    private data class GanttBand(
        val activityType: String,
        val rows: List<List<GanttRow>>
    )

    /** 与页面一致：按活动类型分组、贪心排入泳道，重叠活动自动换行 */
    private fun layoutRows(plans: List<VipActivityPlanEntity>): List<GanttBand> {
        val groups = plans.filter { it.startDate != null }.groupBy { it.activityType.ifBlank { "其他" } }
        val types = TYPE_ORDER.filter { groups.containsKey(it) } +
            groups.keys.filter { it !in TYPE_ORDER }.sorted()
        return types.map { type ->
            val items = groups[type].orEmpty().sortedWith(
                compareBy<VipActivityPlanEntity>({ it.startDate }, { it.endDate }, { it.subPlanName })
            )
            val lanes = mutableListOf<MutableList<GanttRow>>()
            val laneFree = mutableListOf<LocalDate>()
            items.forEach { plan ->
                val start = plan.startDate!!.toLocalDate()
                val end = endDayOf(plan, start)
                var lane = laneFree.indexOfFirst { !it.isAfter(start) }
                if (lane < 0) {
                    lane = lanes.size
                    lanes.add(mutableListOf())
                    laneFree.add(end.plusDays(1))
                } else {
                    laneFree[lane] = end.plusDays(1)
                }
                lanes[lane].add(GanttRow(plan, start, end))
            }
            GanttBand(type, lanes)
        }
    }

    private fun endDayOf(plan: VipActivityPlanEntity, start: LocalDate): LocalDate =
        plan.endDate?.toLocalDate()?.takeIf { !it.isBefore(start) } ?: start

    private fun levelText(level: String): String =
        if (level.isBlank() || level == "-") "未分级" else level

    /** 活动条内标题：子计划名称 · 活动等级；未分级只显示名称（与页面一致） */
    private fun barTitle(plan: VipActivityPlanEntity): String {
        val level = plan.priceLevel
        return if (level.isBlank() || level == "-") plan.subPlanName else "${plan.subPlanName} · $level"
    }

    private fun barColor(plan: VipActivityPlanEntity): String {
        val level = plan.priceLevel
        if (level.isBlank() || level == "-") return TYPE_COLORS[plan.activityType] ?: "#64748b"
        return LEVEL_COLORS[level] ?: "#64748b"
    }

    private fun rgbOf(hex: String): ByteArray {
        val value = hex.removePrefix("#")
        return byteArrayOf(
            value.substring(0, 2).toInt(16).toByte(),
            value.substring(2, 4).toInt(16).toByte(),
            value.substring(4, 6).toInt(16).toByte()
        )
    }

    private fun buildGanttWorkbook(plans: List<VipActivityPlanEntity>): ByteArray {
        val ganttBands = layoutRows(plans)
        val allBars = ganttBands.flatMap { it.rows }.flatten()
        if (allBars.isEmpty()) throw IllegalArgumentException("暂无可导出的活动")

        XSSFWorkbook().use { workbook ->
            val headerFont = workbook.createFont().apply {
                bold = true
                fontHeightInPoints = 10
                color = IndexedColors.WHITE.index
            }
            val barFont = workbook.createFont().apply {
                bold = true
                fontHeightInPoints = 9
                color = IndexedColors.WHITE.index
            }

            fun headerStyle(): XSSFCellStyle = workbook.createCellStyle().apply {
                setFont(headerFont)
                fillForegroundColor = IndexedColors.DARK_BLUE.index
                fillPattern = FillPatternType.SOLID_FOREGROUND
                alignment = HorizontalAlignment.CENTER
                verticalAlignment = VerticalAlignment.CENTER
                wrapText = true
            }

            fun borderedStyle(align: HorizontalAlignment): XSSFCellStyle =
                workbook.createCellStyle().apply {
                    alignment = align
                    verticalAlignment = VerticalAlignment.CENTER
                    borderTop = BorderStyle.THIN
                    borderBottom = BorderStyle.THIN
                    borderLeft = BorderStyle.THIN
                    borderRight = BorderStyle.THIN
                    topBorderColor = IndexedColors.GREY_25_PERCENT.index
                    bottomBorderColor = IndexedColors.GREY_25_PERCENT.index
                    leftBorderColor = IndexedColors.GREY_25_PERCENT.index
                    rightBorderColor = IndexedColors.GREY_25_PERCENT.index
                }

            val textStyle = borderedStyle(HorizontalAlignment.LEFT)
            val centerStyle = borderedStyle(HorizontalAlignment.CENTER)
            val dateStyle = borderedStyle(HorizontalAlignment.CENTER).apply {
                dataFormat = workbook.createDataFormat().getFormat("yyyy-mm-dd hh:mm:ss")
            }
            val emptyStyle = workbook.createCellStyle()
            val bandStyle = workbook.createCellStyle().apply {
                setFillForegroundColor(XSSFColor(rgbOf("#F3F4F6"), null))
                fillPattern = FillPatternType.SOLID_FOREGROUND
            }
            val barStyles = mutableMapOf<String, XSSFCellStyle>()
            fun barStyle(hex: String): XSSFCellStyle = barStyles.getOrPut(hex) {
                workbook.createCellStyle().apply {
                    setFillForegroundColor(XSSFColor(rgbOf(hex), null))
                    fillPattern = FillPatternType.SOLID_FOREGROUND
                    setFont(barFont)
                    alignment = HorizontalAlignment.CENTER
                    verticalAlignment = VerticalAlignment.CENTER
                    wrapText = true
                }
            }

            // ===== 甘特图 sheet：名称/等级/时间写在色块内，左侧仅保留活动类型泳道 =====
            val ganttSheet = workbook.createSheet(GANTT_SHEET_NAME)
            val leftCount = 1
            val headerRow = ganttSheet.createRow(0)
            headerRow.heightInPoints = 24f
            val headStyle = headerStyle()
            headerRow.createCell(0).apply {
                setCellValue(GANTT_TYPE_HEADER)
                cellStyle = headStyle
            }
            val dayHeadStyle = headerStyle()
            val minDay = allBars.minOf { it.startDay }
            val maxDay = allBars.maxOf { it.endDay }
            val dayTotal = ChronoUnit.DAYS.between(minDay, maxDay).toInt() + 1
            for (offset in 0 until dayTotal) {
                headerRow.createCell(leftCount + offset).apply {
                    setCellValue(minDay.plusDays(offset.toLong()).format(DAY_LABEL_FORMAT))
                    cellStyle = dayHeadStyle
                }
            }

            // 每条泳道占一行，同一行内放时间互不冲突的多个活动
            var rowIndex = 1
            ganttBands.forEachIndexed { bandIndex, band ->
                val bandFirstRow = rowIndex
                band.rows.forEach { lane ->
                    val excelRow = ganttSheet.createRow(rowIndex)
                    excelRow.heightInPoints = 34f
                    excelRow.createCell(0).cellStyle = textStyle
                    for (offset in 0 until dayTotal) {
                        excelRow.createCell(leftCount + offset).cellStyle =
                            if (bandIndex % 2 == 1) bandStyle else emptyStyle
                    }

                    lane.forEach { bar ->
                        val plan = bar.plan
                        val color = barColor(plan)
                        val startOffset = ChronoUnit.DAYS.between(minDay, bar.startDay).toInt()
                        val endOffset = ChronoUnit.DAYS.between(minDay, bar.endDay).toInt()
                        for (offset in startOffset..endOffset) {
                            excelRow.getCell(leftCount + offset).cellStyle = barStyle(color)
                        }
                        // 两行文案写入色块起点，整条色块合并为一个单元格
                        val startTime = plan.startDate!!
                        val endTime = plan.endDate ?: startTime
                        excelRow.getCell(leftCount + startOffset).setCellValue(
                            "${barTitle(plan)}\n" +
                                "${startTime.format(BAR_TIME_FORMAT)} ~ ${endTime.format(BAR_TIME_FORMAT)}"
                        )
                        if (endOffset > startOffset) {
                            ganttSheet.addMergedRegion(
                                CellRangeAddress(
                                    excelRow.rowNum,
                                    excelRow.rowNum,
                                    leftCount + startOffset,
                                    leftCount + endOffset
                                )
                            )
                        }
                    }
                    rowIndex++
                }

                // 活动类型纵跨整个泳道组，充当泳道轴
                ganttSheet.getRow(bandFirstRow).getCell(0).setCellValue(band.activityType)
                if (rowIndex - bandFirstRow > 1) {
                    ganttSheet.addMergedRegion(CellRangeAddress(bandFirstRow, rowIndex - 1, 0, 0))
                }
            }

            ganttSheet.setColumnWidth(0, 14 * 256)
            for (offset in 0 until dayTotal) {
                ganttSheet.setColumnWidth(leftCount + offset, 10 * 256)
            }
            ganttSheet.createFreezePane(leftCount, 1)

            // ===== 活动明细 sheet =====
            val detailSheet = workbook.createSheet(DETAIL_SHEET_NAME)
            val detailHeader = detailSheet.createRow(0)
            detailHeader.heightInPoints = 22f
            val detailHeadStyle = headerStyle()
            DETAIL_HEADERS.forEachIndexed { index, title ->
                detailHeader.createCell(index).apply {
                    setCellValue(title)
                    cellStyle = detailHeadStyle
                }
            }
            plans.forEachIndexed { index, plan ->
                val row = detailSheet.createRow(index + 1)
                row.heightInPoints = 18f
                fun text(col: Int, value: String) = row.createCell(col).apply {
                    setCellValue(value)
                    cellStyle = textStyle
                }
                text(0, plan.mainPlanId)
                text(1, plan.mainPlanName)
                text(2, plan.activityDesc.orEmpty())
                text(3, plan.subPlanId.orEmpty())
                text(4, plan.subPlanName)
                text(5, plan.activityType)
                text(6, levelText(plan.priceLevel))

                val startDate = plan.startDate
                if (startDate != null) {
                    val endDate = plan.endDate ?: startDate
                    row.createCell(7).apply { setCellValue(startDate); cellStyle = dateStyle }
                    row.createCell(8).apply { setCellValue(endDate); cellStyle = dateStyle }
                    row.createCell(9).apply {
                        setCellValue((ChronoUnit.DAYS.between(startDate.toLocalDate(), endDate.toLocalDate()) + 1).toDouble())
                        cellStyle = centerStyle
                    }
                } else {
                    row.createCell(7).cellStyle = textStyle
                    row.createCell(8).cellStyle = textStyle
                    row.createCell(9).cellStyle = textStyle
                }
                text(10, plan.remark)
            }
            intArrayOf(12, 26, 40, 14, 34, 12, 12, 19, 19, 8, 30).forEachIndexed { index, width ->
                detailSheet.setColumnWidth(index, width * 256)
            }
            detailSheet.createFreezePane(0, 1)

            val out = ByteArrayOutputStream()
            workbook.write(out)
            return out.toByteArray()
        }
    }

    fun options(): VipActivityPlanOptions {
        val types = mapper.selectList(
            QueryWrapper<VipActivityPlanEntity>()
                .select("DISTINCT activity_type")
                .ne("activity_type", "")
        ).map { it.activityType }.filter { it.isNotBlank() }
        val levels = mapper.selectList(
            QueryWrapper<VipActivityPlanEntity>()
                .select("DISTINCT price_level")
                .ne("price_level", "")
        ).map { it.priceLevel }.filter { it.isNotBlank() }

        // 主计划 ID/名称按最新行取值，供批量筛选与新建时选择已有主计划
        val mainPlans = mapper.selectList(
            QueryWrapper<VipActivityPlanEntity>()
                .select("main_plan_id", "main_plan_name")
                .ne("main_plan_id", "")
                .orderByDesc("id")
        ).groupBy { it.mainPlanId }
            .map { (id, rows) ->
                VipActivityPlanOptionItem(
                    id = id,
                    name = rows.firstOrNull { it.mainPlanName.isNotBlank() }?.mainPlanName.orEmpty()
                )
            }
            .sortedBy { it.id }

        val subPlans = mapper.selectList(
            QueryWrapper<VipActivityPlanEntity>()
                .select("sub_plan_id", "sub_plan_name")
                .isNotNull("sub_plan_id")
                .ne("sub_plan_id", "")
                .orderByDesc("id")
        ).mapNotNull { row ->
            val id = row.subPlanId ?: return@mapNotNull null
            VipActivityPlanOptionItem(id = id, name = row.subPlanName)
        }.distinctBy { it.id }.sortedBy { it.id }

        return VipActivityPlanOptions(
            activityTypes = orderValues(types, TYPE_ORDER),
            priceLevels = orderValues(levels, LEVEL_ORDER),
            mainPlans = mainPlans,
            subPlans = subPlans
        )
    }

    fun add(entity: VipActivityPlanEntity): Long {
        normalizeAndValidate(entity, requireId = false)
        entity.id = null
        entity.source = SOURCE_MANUAL
        val now = LocalDateTime.now()
        entity.createTime = now
        entity.updateTime = now
        mapper.insert(entity)
        return entity.id ?: throw IllegalStateException("ID生成失败")
    }

    fun update(entity: VipActivityPlanEntity): Boolean {
        val id = entity.id ?: throw IllegalArgumentException("缺少ID")
        val existing = mapper.selectById(id) ?: throw IllegalArgumentException("活动计划不存在：$id")
        normalizeAndValidate(entity, requireId = true)
        existing.mainPlanId = entity.mainPlanId
        existing.mainPlanName = entity.mainPlanName
        existing.activityDesc = entity.activityDesc
        existing.subPlanId = entity.subPlanId
        existing.subPlanName = entity.subPlanName
        existing.priceLevel = entity.priceLevel
        existing.activityType = entity.activityType
        existing.startDate = entity.startDate
        existing.endDate = entity.endDate
        existing.remark = entity.remark
        existing.updateTime = LocalDateTime.now()
        return mapper.updateById(existing) > 0
    }

    fun updateRemark(id: Long, remark: String): Boolean {
        val value = remark.trim()
        require(value.length <= 500) { "备注不能超过500个字符" }
        val existing = mapper.selectById(id) ?: throw IllegalArgumentException("活动计划不存在：$id")
        existing.remark = value
        existing.updateTime = LocalDateTime.now()
        return mapper.updateById(existing) > 0
    }

    fun delete(id: Long): Boolean {
        return mapper.deleteById(id) > 0
    }

    /**
     * 导入 Excel：首行表头，列为
     * 主计划ID / 主计划名称 / 活动说明 / 子计划ID / 子计划名称 / 价格等级 / 活动类型 / 活动开始时间 / 活动结束时间。
     * 主计划三列在 Excel 中为合并单元格，空白时沿用上一行。
     */
    @Transactional
    fun importExcel(file: MultipartFile): VipActivityPlanImportResult {
        val rows = try {
            parseWorkbook(file)
        } catch (e: Exception) {
            log.warn("活动计划 Excel 解析失败", e)
            return VipActivityPlanImportResult(
                success = false,
                message = "无法解析 Excel 文件：${e.message}"
            )
        }
        if (rows.errors.isNotEmpty()) {
            return VipActivityPlanImportResult(
                success = false,
                message = "导入失败，请修正后重试",
                totalRows = rows.plans.size,
                errors = rows.errors
            )
        }
        if (rows.plans.isEmpty()) {
            return VipActivityPlanImportResult(
                success = false,
                message = "未读取到有效数据行"
            )
        }

        val now = LocalDateTime.now()
        val existingRows = mapper.selectList(
            QueryWrapper<VipActivityPlanEntity>().isNotNull("sub_plan_id")
        ).associateBy { it.subPlanId }
        var inserted = 0
        var updated = 0

        rows.plans.forEach { plan ->
            val subPlanId = plan.subPlanId!!
            val existing = existingRows[subPlanId]
            if (existing == null) {
                plan.source = SOURCE_IMPORT
                plan.createTime = now
                plan.updateTime = now
                mapper.insert(plan)
                inserted++
            } else {
                existing.mainPlanId = plan.mainPlanId
                existing.mainPlanName = plan.mainPlanName
                existing.activityDesc = plan.activityDesc
                existing.subPlanName = plan.subPlanName
                existing.priceLevel = plan.priceLevel
                existing.activityType = plan.activityType
                existing.startDate = plan.startDate
                existing.endDate = plan.endDate
                existing.updateTime = now
                mapper.updateById(existing)
                updated++
            }
        }

        return VipActivityPlanImportResult(
            success = true,
            message = "导入完成：新增 $inserted，更新 $updated",
            totalRows = rows.plans.size,
            inserted = inserted,
            updated = updated
        )
    }

    /** 导入模板：表头与解析字段一致，另附填写说明 sheet */
    fun buildImportTemplate(): VipActivityPlanTemplateFile {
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

            val sheet = workbook.createSheet("活动计划")
            val header = sheet.createRow(0)
            header.heightInPoints = 24f
            IMPORT_HEADERS.forEachIndexed { index, title ->
                header.createCell(index).apply {
                    setCellValue(title)
                    cellStyle = headStyle
                }
            }
            intArrayOf(12, 26, 40, 14, 34, 12, 14, 21, 21).forEachIndexed { index, width ->
                sheet.setColumnWidth(index, width * 256)
            }
            sheet.createFreezePane(0, 1)

            val notes = workbook.createSheet("填写说明")
            notes.createRow(0).apply {
                createCell(0).apply {
                    setCellValue("列名")
                    cellStyle = headStyle
                }
                createCell(1).apply {
                    setCellValue("填写说明")
                    cellStyle = headStyle
                }
            }
            TEMPLATE_NOTES.forEachIndexed { index, (name, note) ->
                val row = notes.createRow(index + 1)
                row.createCell(0).setCellValue(name)
                row.createCell(1).setCellValue(note)
            }
            notes.setColumnWidth(0, 16 * 256)
            notes.setColumnWidth(1, 72 * 256)

            val out = ByteArrayOutputStream()
            workbook.write(out)
            return VipActivityPlanTemplateFile("活动计划导入模板.xlsx", out.toByteArray())
        }
    }

    private fun buildWrapper(
        keyword: String?,
        activityType: String?,
        priceLevel: String?,
        startDate: LocalDate?,
        endDate: LocalDate?,
        mainPlanIds: List<String>? = null,
        subPlanIds: List<String>? = null,
        status: String? = null
    ): QueryWrapper<VipActivityPlanEntity> {
        val wrapper = QueryWrapper<VipActivityPlanEntity>()
        if (!keyword.isNullOrBlank()) {
            val value = keyword.trim()
            wrapper.and { w ->
                w.like("main_plan_id", value)
                    .or().like("main_plan_name", value)
                    .or().like("sub_plan_id", value)
                    .or().like("sub_plan_name", value)
                    .or().like("remark", value)
            }
        }
        if (!activityType.isNullOrBlank()) wrapper.eq("activity_type", activityType.trim())
        if (!priceLevel.isNullOrBlank()) wrapper.eq("price_level", priceLevel.trim())
        val statusCode = status?.trim()?.uppercase()
        if (!statusCode.isNullOrEmpty()) {
            val now = LocalDateTime.now()
            when (statusCode) {
                "UPCOMING" -> wrapper.gt("start_date", now)
                "ONGOING" -> wrapper.le("start_date", now).ge("end_date", now)
                "ENDED" -> wrapper.lt("end_date", now)
            }
        }
        val mainIds = mainPlanIds.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (mainIds.isNotEmpty()) wrapper.`in`("main_plan_id", mainIds)
        val subIds = subPlanIds.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (subIds.isNotEmpty()) wrapper.`in`("sub_plan_id", subIds)
        // 时间段按“日”重叠：结束时间落在查询起始日当天及以后，开始时间不晚于查询结束日当天
        if (startDate != null) wrapper.ge("end_date", startDate.atStartOfDay())
        if (endDate != null) wrapper.lt("start_date", endDate.plusDays(1).atStartOfDay())
        return wrapper
    }

    private fun orderValues(values: List<String>, preferred: List<String>): List<String> {
        val distinct = values.distinct()
        val known = preferred.filter { it in distinct }
        val others = distinct.filter { it !in preferred }.sorted()
        return known + others
    }

    private fun normalizeAndValidate(entity: VipActivityPlanEntity, requireId: Boolean) {
        if (requireId && entity.id == null) throw IllegalArgumentException("缺少ID")
        entity.mainPlanId = entity.mainPlanId.trim()
        entity.mainPlanName = entity.mainPlanName.trim()
        entity.activityDesc = entity.activityDesc?.trim()?.takeIf { it.isNotEmpty() }
        entity.subPlanId = entity.subPlanId?.trim()?.takeIf { it.isNotEmpty() }
        entity.subPlanName = entity.subPlanName.trim()
        entity.priceLevel = entity.priceLevel.trim().ifEmpty { "-" }
        entity.activityType = entity.activityType.trim()
        entity.remark = entity.remark.trim()

        require(entity.mainPlanId.isNotEmpty()) { "主计划ID不能为空" }
        require(entity.mainPlanName.isNotEmpty()) { "主计划名称不能为空" }
        require(entity.subPlanId != null) { "子计划ID不能为空" }
        require(entity.subPlanName.isNotEmpty()) { "子计划名称不能为空" }
        require(entity.activityType.isNotEmpty()) { "活动类型不能为空" }
        val start = entity.startDate ?: throw IllegalArgumentException("请选择活动开始时间")
        val end = entity.endDate ?: throw IllegalArgumentException("请选择活动结束时间")
        require(!end.isBefore(start)) { "活动结束时间不能早于开始时间" }
        require(entity.mainPlanId.length <= 32) { "主计划ID不能超过32个字符" }
        require(entity.mainPlanName.length <= 255) { "主计划名称不能超过255个字符" }
        require(entity.subPlanId == null || entity.subPlanId!!.length <= 32) { "子计划ID不能超过32个字符" }
        require(entity.subPlanName.length <= 255) { "子计划名称不能超过255个字符" }
        require(entity.priceLevel.length <= 32) { "价格等级不能超过32个字符" }
        require(entity.activityType.length <= 32) { "活动类型不能超过32个字符" }
        require(entity.remark.length <= 500) { "备注不能超过500个字符" }

        val subPlanId = entity.subPlanId
        if (subPlanId != null) {
            val wrapper = QueryWrapper<VipActivityPlanEntity>().eq("sub_plan_id", subPlanId)
            if (entity.id != null) wrapper.ne("id", entity.id)
            val conflict = mapper.selectOne(wrapper.last("LIMIT 1"))
            require(conflict == null) { "子计划ID[$subPlanId]已存在" }
        }
    }

    private data class ParsedRows(
        val plans: List<VipActivityPlanEntity>,
        val errors: List<String>
    )

    private fun parseWorkbook(file: MultipartFile): ParsedRows {
        val plans = mutableListOf<VipActivityPlanEntity>()
        val errors = mutableListOf<String>()
        val seen = mutableSetOf<String>()

        file.inputStream.use { input ->
            WorkbookFactory.create(input).use { workbook ->
            val sheet = workbook.getSheetAt(0) ?: return ParsedRows(emptyList(), listOf("Excel 中没有工作表"))
            val headerRow = sheet.getRow(sheet.firstRowNum)
                ?: return ParsedRows(emptyList(), listOf("Excel 缺少表头"))
            val header = mutableMapOf<String, Int>()
            for (i in 0 until headerRow.lastCellNum.toInt()) {
                val name = cellText(headerRow.getCell(i)).trim()
                if (name.isNotEmpty()) header[name] = i
            }
            val required = listOf("子计划ID", "子计划名称", "活动类型", "活动开始时间", "活动结束时间")
            val missing = required.filter { it !in header }
            if (missing.isNotEmpty()) {
                return ParsedRows(emptyList(), listOf("缺少必需列：${missing.joinToString("、")}"))
            }

            var lastMainPlanId = ""
            var lastMainPlanName = ""
            var lastDesc: String? = null
            val lastRow = sheet.lastRowNum
            for (rowIndex in sheet.firstRowNum + 1..lastRow) {
                val row = sheet.getRow(rowIndex) ?: continue
                val rowNo = rowIndex + 1

                val rowMainPlanId = cellAt(row, header["主计划ID"]).trim()
                val rowMainPlanName = cellAt(row, header["主计划名称"]).trim()
                val rowDesc = cellAt(row, header["活动说明"]).trim()
                // 合并单元格：主计划ID 为空表示沿用上一行；出现新ID时说明整组字段重新开始
                if (rowMainPlanId.isNotEmpty()) {
                    lastMainPlanId = rowMainPlanId
                    lastMainPlanName = rowMainPlanName
                    lastDesc = rowDesc.ifEmpty { null }
                } else {
                    if (rowMainPlanName.isNotEmpty()) lastMainPlanName = rowMainPlanName
                    if (rowDesc.isNotEmpty()) lastDesc = rowDesc
                }
                val mainPlanId = lastMainPlanId
                val mainPlanName = lastMainPlanName
                val desc = lastDesc ?: ""

                val subPlanId = cellText(row.getCell(header.getValue("子计划ID"))).trim()
                val subPlanName = cellText(row.getCell(header.getValue("子计划名称"))).trim()
                val type = cellText(row.getCell(header.getValue("活动类型"))).trim()
                val startText = cellText(row.getCell(header.getValue("活动开始时间"))).trim()
                val endText = cellText(row.getCell(header.getValue("活动结束时间"))).trim()
                if (subPlanId.isEmpty() && subPlanName.isEmpty() && type.isEmpty() &&
                    startText.isEmpty() && endText.isEmpty()
                ) {
                    continue
                }

                if (subPlanId.isEmpty()) {
                    errors += "第${rowNo}行：子计划ID不能为空"
                    continue
                }
                if (!seen.add(subPlanId)) {
                    errors += "第${rowNo}行：子计划ID[$subPlanId]在文件中重复"
                    continue
                }
                var valid = true
                if (subPlanName.isEmpty()) {
                    errors += "第${rowNo}行：子计划名称不能为空"
                    valid = false
                }
                if (type.isEmpty()) {
                    errors += "第${rowNo}行：活动类型不能为空"
                    valid = false
                }
                val start = parseDateTime(row.getCell(header.getValue("活动开始时间")))
                val end = parseDateTime(row.getCell(header.getValue("活动结束时间")))
                if (start == null) {
                    errors += "第${rowNo}行：活动开始时间无法识别（$startText）"
                    valid = false
                }
                if (end == null) {
                    errors += "第${rowNo}行：活动结束时间无法识别（$endText）"
                    valid = false
                }
                if (start != null && end != null && end.isBefore(start)) {
                    errors += "第${rowNo}行：活动结束时间早于开始时间"
                    valid = false
                }
                if (!valid) continue

                val level = cellAt(row, header["价格等级"]).trim().ifEmpty { "-" }
                plans += VipActivityPlanEntity(
                    mainPlanId = mainPlanId,
                    mainPlanName = mainPlanName,
                    activityDesc = desc.ifEmpty { null },
                    subPlanId = subPlanId,
                    subPlanName = subPlanName,
                    priceLevel = level,
                    activityType = type,
                    startDate = start,
                    endDate = end,
                    remark = ""
                )
                if (errors.size >= 50) break
            }
            }
        }
        return ParsedRows(plans, errors)
    }

    private fun cellAt(row: Row, index: Int?): String {
        if (index == null || index < 0) return ""
        return cellText(row.getCell(index))
    }

    private fun cellText(cell: Cell?): String {
        if (cell == null) return ""
        return when (cell.cellType) {
            CellType.STRING -> cell.stringCellValue
            CellType.NUMERIC -> {
                if (DateUtil.isCellDateFormatted(cell)) {
                    cell.localDateTimeCellValue.format(DATETIME_TEXT_FORMAT)
                } else {
                    textFormatter.formatCellValue(cell)
                }
            }
            CellType.BOOLEAN -> cell.booleanCellValue.toString()
            CellType.FORMULA -> textFormatter.formatCellValue(cell)
            else -> ""
        }
    }

    /** 解析到秒；只写了日期的单元格按当天 00:00:00 处理 */
    private fun parseDateTime(cell: Cell?): LocalDateTime? {
        if (cell == null) return null
        if (cell.cellType == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
            return cell.localDateTimeCellValue
        }
        val text = cellText(cell).trim()
        if (text.isEmpty()) return null
        runCatching { return LocalDateTime.parse(text) }
        for (pattern in DATETIME_PATTERNS) {
            runCatching { return LocalDateTime.parse(text, pattern) }
        }
        val datePart = text.substringBefore(' ').substringBefore('T')
        for (pattern in DATE_PATTERNS) {
            runCatching { return LocalDate.parse(datePart, pattern).atStartOfDay() }
        }
        return null
    }
}