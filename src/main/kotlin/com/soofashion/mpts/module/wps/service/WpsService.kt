package com.soofashion.mpts.module.wps.service

import com.soofashion.mpts.common.util.RedisUtil
import com.soofashion.mpts.module.inventory.service.StockoutForecastCache
import com.soofashion.mpts.module.system.service.SysConfigService
import com.soofashion.mpts.module.wps.dto.WpsArrivalOption
import com.soofashion.mpts.module.wps.dto.WpsDocItem
import com.soofashion.mpts.module.wps.dto.WpsDocRequest
import com.soofashion.mpts.module.wps.dto.WpsImportRequest
import com.soofashion.mpts.module.wps.dto.WpsImportResult
import com.soofashion.mpts.module.wps.dto.WpsPreview
import com.soofashion.mpts.module.wps.dto.WpsPreviewRow
import com.soofashion.mpts.module.wps.dto.WpsStatus
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * 金山文档（WPS 开放平台）补货在途对接。
 *
 * 表格固定读取「条码 / 补单数量 / 回货时间」三列，导入后按
 * 条码 + 回货日期 落库到 inventory_in_transit，断货预估按所选回货时间计入在途。
 */
@Service
class WpsService(
    private val client: WpsApiClient,
    private val sysConfigService: SysConfigService,
    private val jdbcTemplate: JdbcTemplate,
    private val redisUtil: RedisUtil,
    private val forecastCache: StockoutForecastCache
) {
    private val log = LoggerFactory.getLogger(javaClass)

    companion object {
        private const val KEY_DOC_LINK = "wps.doc_link"
        private const val KEY_DOC_TOKEN = "wps.doc_token"
        private const val KEY_CALLBACK_BASE = "wps.callback_base"
        private const val KEY_LAST_AT = "wps.last_import_at"
        private const val KEY_LAST_COUNT = "wps.last_import_count"
        private const val STATE_PREFIX = "wps:oauth:state:"
        private const val STATE_TTL_MINUTES = 10L

        private const val MAX_SCAN_ROWS = 30
        private const val MAX_DATA_ROWS = 20_000
        private const val CHUNK_ROWS = 500
        private const val PREVIEW_LIMIT = 1000

        private val BARCODE_HEADERS = setOf("条码", "商品条码", "条形码", "sku条码")
        private val QTY_HEADERS = setOf("补单数量", "补货数量", "补单数")
        private val ARRIVAL_HEADERS = setOf("回货时间", "回货日期", "预计回货时间", "到货时间", "预计到货时间")

        private val DATE_PATTERNS = listOf(
            DateTimeFormatter.ofPattern("yyyy-M-d"),
            DateTimeFormatter.ofPattern("yyyy/M/d"),
            DateTimeFormatter.ofPattern("yyyy.M.d"),
            DateTimeFormatter.ofPattern("yyyy年M月d日")
        )
        private val SHORT_DATE_PATTERNS = listOf(
            DateTimeFormatter.ofPattern("M-d"),
            DateTimeFormatter.ofPattern("M/d"),
            DateTimeFormatter.ofPattern("M月d日")
        )
    }

    private data class ParsedRow(
        val barcode: String,
        val qty: Int,
        val arrival: LocalDate
    )

    private data class ParsedSheet(
        val title: String,
        val sheetName: String,
        val rows: List<ParsedRow>,
        val invalidRows: Int
    )

    fun status(callbackBase: String): WpsStatus {
        val configured = client.configured()
        val authorized = configured && client.authorized()
        return WpsStatus(
            configured = configured,
            authorized = authorized,
            authorizedAt = client.authorizedAt(),
            appId = client.appId(),
            docLink = sysConfigService.getValue(KEY_DOC_LINK),
            docToken = sysConfigService.getValue(KEY_DOC_TOKEN),
            callbackUrl = callbackUrl(callbackBase),
            lastImportAt = sysConfigService.getValue(KEY_LAST_AT).takeIf { it.isNotBlank() },
            lastImportCount = sysConfigService.getValue(KEY_LAST_COUNT).toIntOrNull() ?: 0
        )
    }

    fun callbackUrl(requestBase: String): String {
        val configured = sysConfigService.getValue(KEY_CALLBACK_BASE).trim().trimEnd('/')
        val base = configured.ifBlank { requestBase.trimEnd('/') }
        return "$base/api/wps/callback"
    }

    /** 生成授权地址；state 存 Redis 并携带授权完成后的前端跳转地址 */
    fun authUrl(callbackBase: String, redirect: String?): String {
        if (!client.configured()) throw WpsException("请先在系统配置中填写 WPS 开放平台 AppID / AppSecret")
        val target = sanitizeRedirect(redirect, callbackBase)
        val state = UUID.randomUUID().toString().replace("-", "")
        redisUtil.set(STATE_PREFIX + state, target, STATE_TTL_MINUTES, TimeUnit.MINUTES)
        return client.buildAuthUrl(callbackUrl(callbackBase), state)
    }

    /** 授权回调：成功或失败都 302 回断货预估页，由前端提示结果 */
    fun handleCallback(code: String?, state: String?, error: String?, callbackBase: String): String {
        val stateKey = state?.let { STATE_PREFIX + it }
        val target = stateKey?.let { redisUtil.get(it) as? String }
            ?: defaultRedirect(callbackBase)
        if (stateKey != null) redisUtil.delete(stateKey)
        val failReason = error?.takeIf { it.isNotBlank() }
            ?: if (code.isNullOrBlank()) "未返回授权码" else null
        if (failReason != null) {
            return withQuery(target, "wps=error&reason=${encode(failReason)}")
        }
        return try {
            client.exchangeCode(code!!)
            withQuery(target, "wps=ok")
        } catch (e: WpsException) {
            log.warn("金山文档授权失败：{}", e.message)
            withQuery(target, "wps=error&reason=${encode(e.message ?: "授权失败")}")
        }
    }

    fun docs(keyword: String?): List<WpsDocItem> {
        requireAuthorized()
        return client.listFiles(keyword).map { (name, idAndTime) ->
            val modified = idAndTime.second.takeIf { it > 0 }
                ?.let { LocalDateTime.ofInstant(Instant.ofEpochSecond(it), ZoneId.systemDefault()).toString() }
            WpsDocItem(name = name, token = idAndTime.first, modifiedAt = modified)
        }
    }

    /** 保存补货表格：支持文档链接或文档ID，保存前校验表格可读 */
    fun saveDoc(request: WpsDocRequest) {
        val linkInput = request.link?.trim().orEmpty()
        val directToken = request.token?.trim().orEmpty()
        if (linkInput.isBlank() && directToken.isBlank()) {
            throw WpsException("请填写文档链接或选择文档")
        }
        requireAuthorized()
        val candidates = LinkedHashSet<String>()
        if (directToken.isNotBlank()) candidates += directToken
        if (linkInput.isNotBlank()) tokenFromLink(linkInput)?.let { candidates += it }
        if (candidates.isEmpty()) throw WpsException("无法识别文档链接，请直接粘贴文档ID")
        var token: String? = null
        var lastError: Exception? = null
        for (candidate in candidates) {
            try {
                client.sheets(candidate)
                token = candidate
                break
            } catch (e: Exception) {
                lastError = e
            }
        }
        if (token == null) {
            throw WpsException(
                "无法读取该文档（${lastError?.message ?: "未知错误"}）。kdocs 分享链接可能无法直接解析，" +
                    "请在文档列表中选择该表格，或粘贴文档ID"
            )
        }
        val values = mutableListOf(KEY_DOC_TOKEN to token)
        if (linkInput.isNotBlank()) values += KEY_DOC_LINK to linkInput
        sysConfigService.upsertValues(values)
    }

    /** 读取补货表格并复用断货预估缓存失效 */
    fun preview(): WpsPreview {
        val parsed = parseDoc()
        val grouped = parsed.rows
            .groupingBy { it.barcode to it.arrival }
            .fold(0) { acc, row -> acc + row.qty }
        val arrivals = parsed.rows.groupBy { it.arrival }
            .map { (date, rows) ->
                WpsArrivalOption(
                    date = date.toString(),
                    qty = rows.sumOf { it.qty.toLong() },
                    barcodeCount = rows.map { it.barcode }.distinct().size
                )
            }
            .sortedBy { it.date }
        val previewRows = grouped.entries
            .sortedWith(compareBy({ it.key.second }, { it.key.first }))
            .take(PREVIEW_LIMIT)
            .map { (key, qty) ->
                WpsPreviewRow(barcode = key.first, qty = qty, arrival = key.second.toString())
            }
        return WpsPreview(
            docTitle = parsed.title,
            sheetName = parsed.sheetName,
            rows = previewRows,
            arrivals = arrivals,
            totalRows = grouped.size,
            invalidRows = parsed.invalidRows,
            totalQty = parsed.rows.sumOf { it.qty.toLong() }
        )
    }

    /**
     * 导入补货在途：arrivals 为空导入整表（先清空在途表），否则仅替换所选回货日期。
     */
    @Transactional
    fun import(request: WpsImportRequest, username: String): WpsImportResult {
        val parsed = parseDoc()
        val selected = request.arrivals
            ?.mapNotNull { it.trim().takeIf { v -> v.isNotEmpty() }?.let { v -> parseDate(v) } }
            ?.toSortedSet()
            .orEmpty()
        val sourceRows = if (selected.isEmpty()) parsed.rows else parsed.rows.filter { it.arrival in selected }
        if (sourceRows.isEmpty()) {
            return WpsImportResult(skippedRows = parsed.invalidRows, message = "所选回货时间没有可导入的数据")
        }
        val grouped = sourceRows
            .groupingBy { it.barcode to it.arrival }
            .fold(0) { acc, row -> acc + row.qty }
            .filterValues { it > 0 }
        val docToken = sysConfigService.getValue(KEY_DOC_TOKEN)

        if (selected.isEmpty()) {
            jdbcTemplate.update("DELETE FROM inventory_in_transit")
        } else {
            val placeholders = selected.joinToString(",") { "?" }
            jdbcTemplate.update(
                "DELETE FROM inventory_in_transit WHERE expected_date IN ($placeholders)",
                *selected.map { java.sql.Date.valueOf(it) as Any }.toTypedArray()
            )
        }
        val args = grouped.entries.map { (key, qty) ->
            arrayOf<Any>(key.first, qty, java.sql.Date.valueOf(key.second), docToken, username)
        }
        if (args.isNotEmpty()) {
            jdbcTemplate.batchUpdate(
                "INSERT INTO inventory_in_transit (barcode, qty, expected_date, doc_token, imported_by, imported_at) " +
                    "VALUES (?, ?, ?, ?, ?, NOW()) ON DUPLICATE KEY UPDATE qty = VALUES(qty), " +
                    "imported_by = VALUES(imported_by), imported_at = NOW()",
                args
            )
        }
        val arrivals = grouped.keys.map { it.second.toString() }.distinct().sorted()
        sysConfigService.upsertValues(
            listOf(
                KEY_LAST_AT to LocalDateTime.now().toString(),
                KEY_LAST_COUNT to grouped.size.toString()
            )
        )
        forecastCache.invalidate()
        return WpsImportResult(
            barcodeCount = grouped.keys.map { it.first }.distinct().size,
            totalQty = grouped.values.sumOf { it.toLong() },
            arrivals = arrivals,
            skippedRows = parsed.invalidRows,
            message = "导入完成"
        )
    }

    private fun requireAuthorized() {
        if (!client.configured()) throw WpsException("请先在系统配置中填写 WPS 开放平台 AppID / AppSecret")
        if (!client.authorized()) throw WpsException("尚未授权金山文档，请先完成授权")
    }

    private fun parseDoc(): ParsedSheet {
        requireAuthorized()
        val token = sysConfigService.getValue(KEY_DOC_TOKEN).trim()
        if (token.isBlank()) throw WpsException("请先配置补货在途表格文档")
        val sheets = client.sheets(token).filter { it.visible }
        if (sheets.isEmpty()) throw WpsException("文档没有可读取的工作表")
        var firstError: Exception? = null
        for (sheet in sheets) {
            try {
                val parsed = parseSheet(token, sheet)
                if (parsed != null) return parsed
            } catch (e: Exception) {
                if (firstError == null) firstError = e
            }
        }
        throw WpsException(
            "未找到同时包含「条码 / 补单数量 / 回货时间」表头的工作表" +
                (firstError?.message?.let { "（$it）" } ?: "")
        )
    }

    private fun parseSheet(fileToken: String, sheet: WpsSheetInfo): ParsedSheet? {
        val rowFrom = sheet.rowFrom
        val colFrom = sheet.colFrom
        val rowTo = minOf(sheet.rowTo, rowFrom + MAX_SCAN_ROWS)
        val colTo = minOf(sheet.colTo, colFrom + 60)
        if (rowTo < rowFrom || colTo < colFrom) return null
        val headCells = client.cells(fileToken, sheet.sheetIdx, rowFrom, rowTo, colFrom, colTo)
        if (headCells.isEmpty()) return null
        val grid = headCells.groupBy { it.row }.mapValues { (_, list) -> list.associateBy { it.col } }

        var headerRow: Int? = null
        var barcodeCol = -1
        var qtyCol = -1
        var arrivalCol = -1
        for (row in rowFrom..rowTo) {
            val cols = grid[row] ?: continue
            var b = -1
            var q = -1
            var a = -1
            cols.forEach { (col, cell) ->
                val text = normalize(cell.text)
                if (b < 0 && text in BARCODE_HEADERS) b = col
                if (q < 0 && text in QTY_HEADERS) q = col
                if (a < 0 && text in ARRIVAL_HEADERS) a = col
            }
            if (b >= 0 && q >= 0 && a >= 0) {
                headerRow = row
                barcodeCol = b
                qtyCol = q
                arrivalCol = a
                break
            }
        }
        val header = headerRow ?: return null

        val dataEnd = minOf(sheet.rowTo, header + MAX_DATA_ROWS)
        val rows = mutableListOf<ParsedRow>()
        var invalid = 0
        var start = header + 1
        while (start <= dataEnd) {
            val end = minOf(dataEnd, start + CHUNK_ROWS - 1)
            val cells = client.cells(
                fileToken, sheet.sheetIdx,
                start, end,
                minOf(barcodeCol, qtyCol, arrivalCol),
                maxOf(barcodeCol, qtyCol, arrivalCol)
            )
            val byRow = cells.groupBy { it.row }.mapValues { (_, list) -> list.associateBy { it.col } }
            for (row in start..end) {
                val cols = byRow[row] ?: continue
                val barcode = cols[barcodeCol]?.text?.trim().orEmpty()
                val qty = parseQty(cols[qtyCol])
                val arrival = parseDateCell(cols[arrivalCol])
                if (barcode.isBlank() && (qty ?: 0) == 0 && arrival == null) continue
                if (barcode.isBlank() || qty == null || qty <= 0 || arrival == null) {
                    invalid++
                    continue
                }
                rows += ParsedRow(barcode, qty, arrival)
            }
            start = end + 1
        }
        val title = client.fileTitle(fileToken).orEmpty()
        return ParsedSheet(title, sheet.name, rows, invalid)
    }

    private fun parseQty(cell: WpsCell?): Int? {
        if (cell == null) return null
        cell.number?.let { return it.toInt() }
        val match = Regex("-?\\d+(\\.\\d+)?").find(cell.text) ?: return null
        return match.value.toDoubleOrNull()?.toInt()
    }

    private fun parseDateCell(cell: WpsCell?): LocalDate? {
        if (cell == null) return null
        cell.number?.let { serial ->
            // Excel 日期序列号（1900 日期系统）
            if (serial >= 20000 && serial <= 80000) {
                return LocalDate.of(1899, 12, 30).plusDays(serial.toLong())
            }
        }
        return parseDate(cell.text)
    }

    private fun parseDate(raw: String?): LocalDate? {
        val text = raw?.trim().orEmpty()
        if (text.isBlank()) return null
        val datePart = text.substringBefore(' ').substringBefore('T')
        for (pattern in DATE_PATTERNS) {
            runCatching { return LocalDate.parse(datePart, pattern) }
        }
        for (pattern in SHORT_DATE_PATTERNS) {
            runCatching {
                val md = java.time.MonthDay.parse(datePart, pattern)
                return md.atYear(LocalDate.now().year)
            }
        }
        runCatching { return LocalDateTime.parse(datePart).toLocalDate() }
        return null
    }

    private fun normalize(text: String): String =
        text.replace("\u3000", "").replace(" ", "").replace("\n", "").replace("\r", "").trim()

    private fun tokenFromLink(link: String): String? {
        val trimmed = link.trim()
        if (!trimmed.contains("://") && !trimmed.contains('/')) return trimmed
        return runCatching {
            val uri = URI(trimmed)
            val queryToken = uri.rawQuery?.split('&')
                ?.map { it.split('=') }
                ?.firstOrNull { it.size == 2 && it[0] in setOf("file_token", "fileToken", "f") }
                ?.get(1)
            if (!queryToken.isNullOrBlank()) return queryToken
            val segments = uri.path.orEmpty()
                .split('/')
                .filter { it.isNotBlank() }
            segments.lastOrNull()?.substringBefore('.')?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun sanitizeRedirect(redirect: String?, callbackBase: String): String {
        val value = redirect?.trim().orEmpty()
        if (value.startsWith("http://") || value.startsWith("https://")) return value
        return defaultRedirect(callbackBase)
    }

    private fun defaultRedirect(callbackBase: String = ""): String {
        val base = callbackBase.trimEnd('/').ifBlank { "/" }
        return withQuery(base + "/inventory/stockout-forecast", "wps=pending")
    }

    private fun withQuery(url: String, query: String): String =
        url + (if (url.contains('?')) "&" else "?") + query

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")
}
