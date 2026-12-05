package com.soofashion.mpts.module.recon.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.recon.dao.OfflineReconBatchMapper
import com.soofashion.mpts.module.recon.dao.OfflineReconOrderMapper
import com.soofashion.mpts.module.recon.dao.OfflineReconStoreMapper
import com.soofashion.mpts.module.recon.entity.OfflineReconBatchEntity
import com.soofashion.mpts.module.recon.entity.OfflineReconOrderEntity
import com.soofashion.mpts.module.recon.entity.OfflineReconStoreEntity
import org.apache.poi.ss.usermodel.Cell
import org.apache.poi.ss.usermodel.CellType
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.DateUtil
import org.apache.poi.ss.usermodel.Row
import org.apache.poi.ss.usermodel.Sheet
import org.apache.poi.ss.usermodel.Workbook
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * 线下业务对账导入：
 * 1. 明细以「衣销易原始发货表 + 非衣销易流转的手工调货表」为准，天猫/唯品会账单只可能比这个范围多，多出的订单不计入明细；
 * 2. 天猫导出按「订单编号 + 物流单号」匹配，唯品会结算表按「订单号」匹配；
 * 3. 唯品会结算表的「销售含税结算金额」即买家实付金额，系统不设结算金额维度；
 * 4. 提成 = 最终实付金额 × 门店提成比例，退款行与不计入行为 0。
 */
@Service
class OfflineReconImportService(
    private val batchMapper: OfflineReconBatchMapper,
    private val orderMapper: OfflineReconOrderMapper,
    private val storeMapper: OfflineReconStoreMapper
) {

    private val log = LoggerFactory.getLogger(OfflineReconImportService::class.java)

    private val periodPattern = Regex("^\\d{4}-(0[1-9]|1[0-2])$")

    @Transactional
    fun import(
        period: String,
        rawFile: MultipartFile,
        tmallFile: MultipartFile,
        vipFile: MultipartFile?,
        manualFile: MultipartFile?,
        operator: String
    ): OfflineReconBatchEntity {
        if (!periodPattern.matches(period)) {
            throw IllegalArgumentException("账期格式应为 YYYY-MM，例如 2026-09")
        }
        if (rawFile.isEmpty) throw IllegalArgumentException("请上传衣销易原始表")
        if (tmallFile.isEmpty) throw IllegalArgumentException("请上传天猫导出订单明细表")

        val startedAt = System.currentTimeMillis()
        log.info(
            "线下对账导入开始 period={} operator={} raw={}B tmall={}B vip={}B manual={}B",
            period, operator, rawFile.size, tmallFile.size, vipFile?.size ?: 0, manualFile?.size ?: 0
        )

        val rawRows = openWorkbook(rawFile).use { it.readRawRows() }
        if (rawRows.isEmpty()) throw IllegalArgumentException("原始表没有可导入的发货记录")
        log.info("线下对账导入阶段=原始表 rows={} 耗时={}ms", rawRows.size, System.currentTimeMillis() - startedAt)

        val tmallRows = openWorkbook(tmallFile).use { it.readTmallRows() }
        val vipRows = if (vipFile != null && !vipFile.isEmpty) {
            openWorkbook(vipFile).use { it.readVipRows() }
        } else emptyList()
        val manualRows = if (manualFile != null && !manualFile.isEmpty) {
            openWorkbook(manualFile).use { it.readManualRows() }
        } else emptyList()
        log.info(
            "线下对账导入阶段=平台表 tmall={} vip={} manual={} 耗时={}ms",
            tmallRows.size, vipRows.size, manualRows.size, System.currentTimeMillis() - startedAt
        )

        val tmallIndex = TmallIndex(tmallRows)
        val vipIndex = vipRows.groupBy { it.orderNo }

        val storeRates = ensureStores(
            (rawRows.map { it.storeName } + manualRows.map { it.storeName })
                .filter { it.isNotBlank() }
                .distinct()
        )

        // 同一账期重复导入直接覆盖
        batchMapper.selectList(QueryWrapper<OfflineReconBatchEntity>().eq("period", period))
            .forEach { old ->
                orderMapper.delete(QueryWrapper<OfflineReconOrderEntity>().eq("batch_id", old.id))
                batchMapper.deleteById(old.id!!)
            }

        val batch = OfflineReconBatchEntity(
            period = period,
            batchName = "${period} 线下业务对账",
            status = "COMPLETED",
            rawFileName = rawFile.originalFilename ?: "",
            tmallFileName = tmallFile.originalFilename ?: "",
            vipFileName = vipFile?.originalFilename ?: "",
            manualFileName = manualFile?.originalFilename ?: "",
            createdBy = operator,
            createTime = LocalDateTime.now(),
            updateTime = LocalDateTime.now()
        )
        batchMapper.insert(batch)
        val batchId = batch.id!!

        val details = mutableListOf<OfflineReconOrderEntity>()
        val seenRawKeys = HashSet<String>()

        rawRows.forEach { raw ->
            val dedupeKey = if (raw.platform == "TMALL") {
                "${raw.originOrderNo}|${raw.expressNo}"
            } else {
                raw.originOrderNo
            }
            val duplicate = !seenRawKeys.add(dedupeKey)

            val entity = OfflineReconOrderEntity(
                batchId = batchId,
                period = period,
                platform = raw.platform,
                sourceType = "SHOP",
                shopOrderNo = raw.shopOrderNo,
                outboundNo = raw.outboundNo,
                originOrderNo = raw.originOrderNo,
                storeName = raw.storeName,
                payTime = raw.payTime,
                dispatchTime = raw.dispatchTime,
                shipTime = raw.shipTime,
                orderStatus = raw.orderStatus,
                warehouse = raw.warehouse,
                mall = raw.mall,
                receiver = raw.receiver,
                phone = raw.phone,
                address = raw.address,
                styleNo = "",
                quantity = raw.quantity,
                orderTotal = raw.orderTotal,
                expressCompany = raw.expressCompany,
                expressNo = raw.expressNo,
                expressStatus = raw.expressStatus,
                commissionRate = storeRates[raw.storeName] ?: OfflineReconStoreEntity.DEFAULT_COMMISSION_RATE
            )

            if (raw.excluded) {
                entity.matchStatus = "EXCLUDED"
                entity.excluded = true
                entity.refundStatus = "NONE"
                entity.remark = "原始表订单状态为${raw.orderStatus}，仅记录不计算"
            } else if (duplicate) {
                entity.matchStatus = "DUPLICATE"
                entity.refundStatus = "NONE"
                entity.remark = "同订单同快递重复记录，金额已合并至首行"
            } else {
                val amount = when (raw.platform) {
                    "TMALL" -> tmallIndex.aggregate(raw.originOrderNo, raw.expressNo)
                    "VIP" -> aggregateVip(vipIndex[raw.originOrderNo])
                    else -> null
                }
                if (amount == null) {
                    entity.matchStatus = "NOT_FOUND"
                    entity.refundStatus = if (raw.platform == "VIP") "REFUNDED" else "UNKNOWN"
                    entity.refunded = raw.platform == "VIP"
                    entity.remark = if (raw.platform == "VIP") {
                        "唯品会结算报表未查询到该订单，按已退款处理"
                    } else {
                        "平台账单未匹配到该订单与快递单号"
                    }
                } else {
                    applyAmount(entity, amount)
                    entity.matchStatus = "MATCHED"
                    if (!amount.byExpress) {
                        entity.remark = "快递单号未在天猫账单中出现，按订单号取整单金额合计"
                    }
                    applyCommission(entity)
                }
            }
            details.add(entity)
        }

        manualRows.forEach { manual ->
            val entity = OfflineReconOrderEntity(
                batchId = batchId,
                period = period,
                platform = "TMALL",
                sourceType = "MANUAL",
                shopOrderNo = "",
                outboundNo = "",
                originOrderNo = manual.orderNo,
                storeName = manual.storeName,
                orderStatus = "手工调货",
                mall = "天猫旗舰店",
                styleNo = manual.styleNo,
                quantity = manual.quantity,
                expressNo = manual.expressNo,
                commissionRate = storeRates[manual.storeName] ?: OfflineReconStoreEntity.DEFAULT_COMMISSION_RATE
            )
            val amount = tmallIndex.aggregate(manual.orderNo, manual.expressNo)
            if (amount == null) {
                entity.matchStatus = "NOT_FOUND"
                entity.refundStatus = "UNKNOWN"
                entity.remark = "手工调货在天猫账单中未匹配到订单与快递单号"
            } else {
                applyAmount(entity, amount)
                entity.matchStatus = "MATCHED"
                entity.remark = "手工调货（非衣销易流转）" +
                    if (amount.byExpress) "" else "；快递单号未命中，按订单号取整单金额合计"
                applyCommission(entity)
            }
            details.add(entity)
        }

        details.forEach { orderMapper.insert(it) }

        batch.rawCount = rawRows.size
        batch.manualCount = manualRows.size
        batch.matchedCount = details.count { it.matchStatus == "MATCHED" }
        batch.unmatchedCount = details.count { it.matchStatus == "NOT_FOUND" }
        batch.refundCount = details.count { it.refundStatus == "REFUNDED" || it.refundStatus == "PARTIAL" }
        batch.excludedCount = details.count { it.excluded }
        batch.payableTotal = details.fold(BigDecimal.ZERO) { a, d -> a + d.payableAmount }.money()
        batch.paidTotal = details.fold(BigDecimal.ZERO) { a, d -> a + d.paidAmount }.money()
        batch.refundTotal = details.fold(BigDecimal.ZERO) { a, d -> a + d.refundAmount }.money()
        batch.finalPaidTotal = details.fold(BigDecimal.ZERO) { a, d -> a + d.finalPaidAmount }.money()
        batch.commissionTotal = details.fold(BigDecimal.ZERO) { a, d -> a + d.commissionAmount }.money()
        batch.updateTime = LocalDateTime.now()
        batchMapper.updateById(batch)

        log.info(
            "线下对账导入完成 period={} raw={} manual={} matched={} unmatched={} refund={} finalPaid={} commission={} 耗时={}ms",
            period, rawRows.size, manualRows.size, batch.matchedCount, batch.unmatchedCount,
            batch.refundCount, batch.finalPaidTotal, batch.commissionTotal,
            System.currentTimeMillis() - startedAt
        )
        return batch
    }

    private fun applyAmount(entity: OfflineReconOrderEntity, amount: PlatformAmount) {
        entity.platformStatus = amount.status
        entity.payableAmount = amount.payable.money()
        entity.paidAmount = amount.paid.money()
        entity.refundAmount = amount.refund.money()
        entity.finalPaidAmount = amount.finalPaid.money()
        entity.refundStatus = amount.refundStatus
        entity.refunded = amount.finalPaid <= BigDecimal.ZERO
    }

    private fun applyCommission(entity: OfflineReconOrderEntity) {
        if (entity.excluded || entity.refunded) return
        if (entity.finalPaidAmount <= BigDecimal.ZERO) return
        entity.commissionAmount = entity.finalPaidAmount.multiply(entity.commissionRate).money()
    }

    /** 唯品会结算表的「销售含税结算金额 / 客退含税结算金额」即买家实付与退款，不另设结算金额维度。 */
    private fun aggregateVip(rows: List<VipRow>?): PlatformAmount? {
        if (rows.isNullOrEmpty()) return null
        val paid = rows.fold(BigDecimal.ZERO) { acc, r -> acc + r.saleAmount }
        val returned = rows.fold(BigDecimal.ZERO) { acc, r -> acc + r.returnAmount }
        val refund = if (returned < BigDecimal.ZERO) returned.negate() else returned
        val finalPaid = (paid - refund).coerceAtLeast(BigDecimal.ZERO)
        val netQty = rows.sumOf { it.saleQty + it.returnQty }
        val refundStatus = when {
            paid <= BigDecimal.ZERO -> "UNPAID"
            refund > BigDecimal.ZERO && (finalPaid <= BigDecimal.ZERO || netQty <= 0) -> "REFUNDED"
            refund > BigDecimal.ZERO -> "PARTIAL"
            else -> "NONE"
        }
        return PlatformAmount(
            status = "唯品会结算",
            payable = paid,
            paid = paid,
            refund = refund,
            finalPaid = finalPaid,
            refundStatus = refundStatus
        )
    }

    private fun ensureStores(storeNames: List<String>): Map<String, BigDecimal> {
        val existing = storeMapper.selectList(null).associateBy { it.storeName }
        storeNames.filter { it !in existing }.forEach { name ->
            storeMapper.insert(
                OfflineReconStoreEntity(
                    storeName = name,
                    commissionRate = OfflineReconStoreEntity.DEFAULT_COMMISSION_RATE,
                    createTime = LocalDateTime.now(),
                    updateTime = LocalDateTime.now()
                )
            )
        }
        return storeMapper.selectList(null).associate { it.storeName to it.commissionRate }
    }

    private fun openWorkbook(file: MultipartFile): Workbook {
        return try {
            WorkbookFactory.create(file.inputStream)
        } catch (e: Exception) {
            throw IllegalArgumentException("无法读取文件 ${file.originalFilename}：${e.message}")
        }
    }

    // ==================== 明细数据模型 ====================

    private data class RawRow(
        val shopOrderNo: String,
        val outboundNo: String,
        val originOrderNo: String,
        val storeName: String,
        val payTime: LocalDateTime?,
        val dispatchTime: LocalDateTime?,
        val shipTime: LocalDateTime?,
        val orderStatus: String,
        val warehouse: String,
        val mall: String,
        val platform: String,
        val receiver: String,
        val phone: String,
        val address: String,
        val quantity: Int,
        val orderTotal: BigDecimal,
        val expressCompany: String,
        val expressNo: String,
        val expressStatus: String,
        val excluded: Boolean
    )

    private data class TmallRow(
        val orderNo: String,
        val subOrderNo: String,
        val status: String,
        val payable: BigDecimal,
        val paid: BigDecimal,
        val refundAmount: BigDecimal,
        val expressNo: String,
        val styleNo: String
    )

    private data class VipRow(
        val orderNo: String,
        val barcode: String,
        val saleQty: Int,
        val returnQty: Int,
        val saleAmount: BigDecimal,
        val returnAmount: BigDecimal
    )

    private data class ManualRow(
        val orderNo: String,
        val storeName: String,
        val styleNo: String,
        val quantity: Int,
        val expressNo: String
    )

    private data class PlatformAmount(
        val status: String,
        val payable: BigDecimal,
        val paid: BigDecimal,
        val refund: BigDecimal,
        val finalPaid: BigDecimal,
        val refundStatus: String,
        /** 天猫账单是否按「订单号+物流单号」精确命中；false 表示只按订单号取整单合计。 */
        val byExpress: Boolean = true
    )

    private class TmallIndex(rows: List<TmallRow>) {
        private val byOrderExpress = HashMap<String, MutableList<TmallRow>>()
        private val byOrder = HashMap<String, MutableList<TmallRow>>()

        init {
            rows.forEach { row ->
                byOrder.getOrPut(row.orderNo) { mutableListOf() }.add(row)
                if (row.expressNo.isNotBlank()) {
                    byOrderExpress.getOrPut("${row.orderNo}|${row.expressNo}") { mutableListOf() }.add(row)
                }
            }
        }

        /** 优先按订单 + 快递精确匹配；快递单号为空或未命中时回退到订单号。 */
        fun aggregate(orderNo: String, expressNo: String): PlatformAmount? {
            val exact = if (expressNo.isNotBlank()) byOrderExpress["$orderNo|$expressNo"] else null
            val rows = exact?.takeIf { it.isNotEmpty() } ?: byOrder[orderNo] ?: return null
            val payable = rows.fold(BigDecimal.ZERO) { acc, r -> acc + r.payable }
            val paid = rows.fold(BigDecimal.ZERO) { acc, r -> acc + r.paid }
            val refund = rows.fold(BigDecimal.ZERO) { acc, r -> acc + r.refundAmount }
            val finalPaid = (paid - refund).coerceAtLeast(BigDecimal.ZERO)
            val status = rows.map { it.status }.filter { it.isNotBlank() }.distinct().joinToString("/")
            val refundStatus = when {
                paid <= BigDecimal.ZERO -> "UNPAID"
                refund > BigDecimal.ZERO && finalPaid <= BigDecimal.ZERO -> "REFUNDED"
                refund > BigDecimal.ZERO -> "PARTIAL"
                else -> "NONE"
            }
            return PlatformAmount(
                status, payable, paid, refund, finalPaid, refundStatus,
                byExpress = exact?.isNotEmpty() == true
            )
        }
    }

    // ==================== Excel 读取 ====================

    private fun Workbook.readRawRows(): List<RawRow> {
        val table = sheetTable(listOf("电商订单号", "原始订单号")) ?: return emptyList()
        return table.rows().mapNotNull { row ->
            val origin = table.text(row, "原始订单号")
            if (origin.isBlank()) return@mapNotNull null
            val mall = table.text(row, "电商商城")
            val platform = when {
                mall.contains("天猫") -> "TMALL"
                mall.contains("唯品会") -> "VIP"
                else -> "OTHER"
            }
            val status = table.text(row, "订单状态")
            RawRow(
                shopOrderNo = table.text(row, "电商订单号"),
                outboundNo = table.text(row, "出库单号"),
                originOrderNo = origin,
                storeName = table.text(row, "所属门店"),
                payTime = table.dateTime(row, "支付时间"),
                dispatchTime = table.dateTime(row, "分单时间"),
                shipTime = table.dateTime(row, "发货时间"),
                orderStatus = status,
                warehouse = table.text(row, "电商仓库"),
                mall = mall,
                platform = platform,
                receiver = table.text(row, "收货人"),
                phone = table.text(row, "联系电话"),
                address = table.text(row, "收货地址"),
                quantity = table.int(row, "总数量").takeIf { it > 0 } ?: 1,
                orderTotal = table.decimal(row, "订单总额"),
                expressCompany = table.text(row, "快递公司"),
                expressNo = table.text(row, "快递单号"),
                expressStatus = table.text(row, "快递状态"),
                excluded = status.contains("拒绝") || status.contains("已取消")
            )
        }.toList()
    }

    private fun Workbook.readTmallRows(): List<TmallRow> {
        val table = sheetTable(listOf("买家实付金额"), listOf("主订单编号", "订单编号")) ?: run {
            throw IllegalArgumentException("天猫导出表缺少「买家实付金额」「订单编号」列")
        }
        val orderCol = if ("主订单编号" in table.headers) "主订单编号" else "订单编号"
        return table.rows().mapNotNull { row ->
            val orderNo = table.text(row, orderCol)
            if (orderNo.isBlank()) return@mapNotNull null
            TmallRow(
                orderNo = orderNo,
                subOrderNo = table.text(row, "子订单编号"),
                status = table.text(row, "订单状态"),
                payable = table.decimal(row, "买家应付货款"),
                paid = table.decimal(row, "买家实付金额"),
                refundAmount = table.decimal(row, "退款金额"),
                expressNo = table.text(row, "物流单号"),
                styleNo = table.text(row, "商家编码")
            )
        }.toList()
    }

    private fun Workbook.readVipRows(): List<VipRow> {
        val table = sheetTable(listOf("订单号", "条码", "销售数量")) ?: run {
            throw IllegalArgumentException("唯品会结算表缺少「订单号」「条码」「销售数量」列")
        }
        return table.rows().mapNotNull { row ->
            val orderNo = table.text(row, "订单号")
            if (orderNo.isBlank()) return@mapNotNull null
            VipRow(
                orderNo = orderNo,
                barcode = table.text(row, "条码"),
                saleQty = table.int(row, "销售数量"),
                returnQty = table.int(row, "客退数量"),
                saleAmount = table.decimal(row, "销售含税结算金额"),
                returnAmount = table.decimal(row, "客退含税结算金额")
            )
        }.toList()
    }

    private fun Workbook.readManualRows(): List<ManualRow> {
        val table = sheetTable(listOf("订单号", "快递号")) ?: return emptyList()
        return table.rows().mapNotNull { row ->
            val orderNo = table.text(row, "订单号")
            if (orderNo.isBlank()) return@mapNotNull null
            ManualRow(
                orderNo = orderNo,
                storeName = table.text(row, "门店名称"),
                styleNo = table.text(row, "款号"),
                quantity = table.int(row, "数量").takeIf { it > 0 } ?: 1,
                expressNo = table.text(row, "快递号")
            )
        }.toList()
    }

    private fun Workbook.sheetTable(required: List<String>, anyOf: List<String> = emptyList()): SheetTable? {
        val anchors = required + anyOf
        for (i in 0 until numberOfSheets) {
            val table = SheetTable(getSheetAt(i), anchors)
            if (!table.headerFound) continue
            if (required.all { it in table.headers } && (anyOf.isEmpty() || anyOf.any { it in table.headers })) {
                return table
            }
        }
        return null
    }

    private class SheetTable(private val sheet: Sheet, anchors: List<String>) {
        private val formatter = DataFormatter()
        val headers: Map<String, Int>
        private val headerRowIndex: Int
        val headerFound: Boolean

        init {
            var foundIndex = -1
            var found: Map<String, Int> = emptyMap()
            for (i in 0 until minOf(sheet.lastRowNum + 1, 20)) {
                val row = sheet.getRow(i) ?: continue
                val map = LinkedHashMap<String, Int>()
                for (c in 0 until row.lastCellNum.toInt().coerceAtLeast(0)) {
                    val name = cellText(row.getCell(c)).replace("\uFEFF", "").trim()
                    if (name.isNotEmpty()) map.putIfAbsent(name, c)
                }
                if (anchors.any { it in map }) {
                    foundIndex = i
                    found = map
                    break
                }
            }
            headerRowIndex = foundIndex
            headers = found
            headerFound = foundIndex >= 0
        }

        fun rows(): Sequence<Row> = sequence {
            if (headerRowIndex < 0) return@sequence
            // 用行迭代器而不是 0..lastRowNum：部分导出表的 dimension 声称有百万空行
            val iterator = sheet.rowIterator()
            while (iterator.hasNext()) {
                val row = iterator.next()
                if (row.rowNum <= headerRowIndex || row.lastCellNum <= 0) continue
                yield(row)
            }
        }

        fun text(row: Row, name: String): String {
            val index = headers[name] ?: return ""
            return cellText(row.getCell(index))
        }

        fun decimal(row: Row, name: String): BigDecimal {
            val value = text(row, name)
            if (value.isBlank()) return BigDecimal.ZERO
            val cleaned = value.replace(",", "").replace("¥", "").replace("￥", "").trim()
            cleaned.toBigDecimalOrNull()?.let { return it }
            return Regex("-?\\d+(\\.\\d+)?").find(cleaned)?.value?.toBigDecimalOrNull()
                ?: BigDecimal.ZERO
        }

        fun int(row: Row, name: String): Int {
            return decimal(row, name).setScale(0, RoundingMode.HALF_UP).toInt()
        }

        fun dateTime(row: Row, name: String): LocalDateTime? {
            val index = headers[name] ?: return null
            val cell = row.getCell(index) ?: return null
            if (cell.cellType == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
                return cell.localDateTimeCellValue
            }
            val value = cellText(cell)
            if (value.isBlank()) return null
            val normalized = value.trim().replace('/', '-')
            val patterns = listOf(
                "yyyy-MM-dd HH:mm:ss",
                "yyyy-MM-dd HH:mm",
                "yyyy-MM-dd",
                "yyyy-M-d H:mm:ss",
                "yyyy-M-d"
            )
            patterns.forEach { pattern ->
                runCatching { return LocalDateTime.parse(normalized, DateTimeFormatter.ofPattern(pattern)) }
                runCatching { return LocalDate.parse(normalized, DateTimeFormatter.ofPattern(pattern)).atStartOfDay() }
            }
            return null
        }

        private fun cellText(cell: Cell?): String {
            if (cell == null) return ""
            return when (cell.cellType) {
                CellType.NUMERIC -> numericText(cell)
                CellType.FORMULA -> formulaText(cell)
                CellType.STRING -> cell.stringCellValue.trim()
                else -> formatter.formatCellValue(cell).trim()
            }
        }

        /**
         * 衣销易导出的订单号/电话/快递单号是字符串常量公式（="xxx"），
         * DataFormatter 无 evaluator 时会返回公式文本（含引号），这里改取缓存结果。
         */
        private fun formulaText(cell: Cell): String = when (cell.cachedFormulaResultType) {
            CellType.NUMERIC -> numericText(cell)
            CellType.STRING -> cell.stringCellValue.trim()
            CellType.BOOLEAN -> cell.booleanCellValue.toString()
            else -> formatter.formatCellValue(cell).trim()
        }

        private fun numericText(cell: Cell): String {
            if (DateUtil.isCellDateFormatted(cell)) return formatter.formatCellValue(cell).trim()
            return BigDecimal(cell.numericCellValue.toString()).stripTrailingZeros().toPlainString()
        }
    }

    private fun BigDecimal.money(): BigDecimal = setScale(2, RoundingMode.HALF_UP)
}
