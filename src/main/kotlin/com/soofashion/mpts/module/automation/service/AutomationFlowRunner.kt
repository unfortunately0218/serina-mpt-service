package com.soofashion.mpts.module.automation.service

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.soofashion.mpts.module.automation.dto.AutomationFilterCondition
import com.soofashion.mpts.module.automation.dto.AutomationFilterExpr
import com.soofashion.mpts.module.automation.dto.AutomationFilterGroup
import com.soofashion.mpts.module.automation.dto.AutomationFilterLeaf
import com.soofashion.mpts.module.notification.service.NotificationService
import com.soofashion.mpts.module.storage.service.FileStorageService
import org.apache.poi.hssf.usermodel.HSSFWorkbook
import org.apache.poi.ss.usermodel.Workbook
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.springframework.stereotype.Service
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * 流程执行器：按 nodes 顺序执行，支持获取数据、条件判断、JS 脚本、通知、导出报表、等待。
 * 变量在 vars 中流转，条件不满足时可跳转到指定节点或提前结束。
 */
@Service
class AutomationFlowRunner(
    private val datasetService: AutomationDatasetService,
    private val jsEngine: AutomationJsEngine,
    private val notificationService: NotificationService,
    private val fileStorageService: FileStorageService,
    private val objectMapper: ObjectMapper
) {

    private val httpClient: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()

    fun run(flowJson: String?, inputs: Map<String, Any?>): Map<String, Any?> {
        val root = objectMapper.readTree(flowJson ?: throw IllegalArgumentException("流程定义为空"))
        val nodes = LinkedHashMap<String, JsonNode>()
        root.path("nodes").forEach { node ->
            val id = node.path("id").asText()
            if (id.isNotBlank()) nodes[id] = node
        }
        require(nodes.isNotEmpty()) { "流程没有任何节点" }
        val order = nodes.keys.toList()
        var currentId = root.path("start").asText().ifBlank { order.first() }
        val vars = LinkedHashMap<String, Any?>()
        val logs = mutableListOf<String>()
        var last: Any? = null
        var steps = 0

        while (currentId.isNotBlank()) {
            if (++steps > 100) throw IllegalStateException("流程节点超过 100 个，疑似死循环")
            val node = nodes[currentId] ?: throw IllegalStateException("节点不存在：$currentId")
            val type = node.path("type").asText()
            val config = node.path("config")
            val nodeName = node.path("name").asText(type)
            var jump: String? = null

            when (type) {
                "fetch" -> {
                    val dataset = config.path("dataset").asText()
                    require(dataset.isNotBlank()) { "节点【$nodeName】未选择数据集" }
                    val filterTree = resolveFilterTree(config, inputs, vars)
                    val limit = config.path("limit").asInt(500)
                    val fields = config.path("fields").takeIf { it.isArray }
                        ?.map { it.asText() }?.filter { it.isNotBlank() }
                    val sortField = config.path("sortField").asText().ifBlank { null }
                    val sortDir = config.path("sortDir").asText().ifBlank { null }
                    val rows = datasetService.query(dataset, filterTree, limit, fields, sortField, sortDir)
                    val output = config.path("outputVar").asText().ifBlank { "rows" }
                    vars[output] = rows
                    last = rows
                    logs += "获取数据($dataset) ${rows.size} 行 -> $output"
                }
                "js" -> {
                    val code = config.path("code").asText()
                    require(code.isNotBlank()) { "节点【$nodeName】没有脚本代码" }
                    val exec = jsEngine.evaluate(code, inputs, vars, last)
                    logs += exec.logs
                    val output = config.path("outputVar").asText().ifBlank { "jsResult" }
                    vars[output] = exec.result
                    last = exec.result
                }
                "condition" -> {
                    val code = config.path("expr").asText()
                    require(code.isNotBlank()) { "条件节点【$nodeName】没有判断表达式" }
                    val value = jsEngine.evalValue(code, inputs + mapOf("vars" to vars), 3000)
                    val passed = truthy(value)
                    logs += "条件判断 ${if (passed) "通过" else "未通过"}"
                    if (!passed) {
                        val falseNext = config.path("falseNext").asText()
                        jump = falseNext.ifBlank { null }
                        if (jump == null) currentId = ""
                    }
                }
                "notify" -> {
                    val to = parseRecipients(config.path("to"))
                    if (to.isNotEmpty()) {
                        val title = renderTemplate(config.path("title").asText("自动化流程通知"), vars)
                        val content = renderTemplate(
                            config.path("content").asText("脚本执行完成"), vars
                        )
                        notificationService.push(
                            to,
                            title.take(128),
                            content.take(500),
                            "/automation/log",
                            "automation",
                            null
                        )
                        logs += "通知已发送：${to.joinToString(",")}"
                    }
                }
                "export" -> {
                    val sourceKey = config.path("source").asText().ifBlank { "rows" }
                    val data = vars[sourceKey] ?: last
                    @Suppress("UNCHECKED_CAST")
                    val rows = (data as? List<*>)?.mapNotNull { it as? Map<String, Any?> }
                        ?: throw IllegalStateException("节点【$nodeName】找不到可导出的数据：$sourceKey")
                    val fileName = renderTemplate(
                        config.path("fileName").asText("自动化报表"), vars
                    ).ifBlank { "自动化报表" }
                    val columns = parseExportColumns(config.path("columns"))
                    val exprs = columns
                        .filter { it.expr.isNotBlank() }
                        .associate { it.key to it.expr }
                    val computed = if (exprs.isEmpty()) {
                        null
                    } else {
                        runCatching { jsEngine.evaluateColumnExpressions(rows, vars, exprs) }
                            .getOrElse { throw IllegalStateException("列计算失败：${it.message}") }
                    }
                    val format = config.path("format").asText("csv").lowercase()
                        .let { if (it == "xlsx" || it == "xls") it else "csv" }
                    val mime = when (format) {
                        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                        "xls" -> "application/vnd.ms-excel"
                        else -> "text/csv;charset=utf-8"
                    }
                    val bytes = if (format == "csv") {
                        buildCsv(rows, columns, computed).toByteArray(StandardCharsets.UTF_8)
                    } else {
                        buildExcel(rows, columns, computed, xlsx = format == "xlsx")
                    }
                    val key = "automation/report/${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"))}/${UUID.randomUUID()}.$format"
                    fileStorageService.store(key, bytes, mime)
                    val url = fileStorageService.getUrl(key)
                    vars["lastReportUrl"] = url
                    vars["lastReportName"] = "$fileName.$format"
                    last = mapOf("file" to "$fileName.$format", "url" to url, "rows" to rows.size)
                    logs += "报表已生成：$fileName.$format（${rows.size} 行）"
                }
                "api" -> {
                    val method = config.path("method").asText("GET").uppercase()
                        .let { if (it in setOf("GET", "POST", "PUT", "PATCH", "DELETE")) it else "GET" }
                    val url = renderApiTemplate(config.path("url").asText(""), inputs, vars)
                    require(url.startsWith("http://") || url.startsWith("https://")) {
                        "节点【$nodeName】请求地址必须以 http:// 或 https:// 开头"
                    }
                    val uri = runCatching { URI.create(url) }
                        .getOrElse { throw IllegalStateException("节点【$nodeName】请求地址无效：${it.message}") }
                    val builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20))
                    var hasContentType = false
                    config.path("headers").takeIf { it.isArray }?.forEach { h ->
                        val name = h.path("key").asText("").trim()
                        val value = renderApiTemplate(h.path("value").asText(""), inputs, vars)
                        if (name.isNotBlank()) {
                            if (name.equals("Content-Type", ignoreCase = true)) hasContentType = true
                            runCatching { builder.header(name, value) }
                                .getOrElse { throw IllegalStateException("节点【$nodeName】请求头无效：$name") }
                        }
                    }
                    val bodyText = config.path("body").asText("")
                    val body = if (bodyText.isNotBlank()) renderApiTemplate(bodyText, inputs, vars) else null
                    if (body != null && !hasContentType) builder.header("Content-Type", "application/json;charset=utf-8")
                    val bodyPublisher = if (body == null) HttpRequest.BodyPublishers.noBody()
                    else HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)
                    builder.method(method, bodyPublisher)
                    val response = runCatching {
                        httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                    }.getOrElse { throw IllegalStateException("节点【$nodeName】接口调用失败：${it.message}") }
                    val status = response.statusCode()
                    val text = response.body() ?: ""
                    if (text.length > 5_000_000) throw IllegalStateException("节点【$nodeName】接口返回超过 5MB，已终止")
                    if (status !in 200..299) {
                        throw IllegalStateException("节点【$nodeName】接口返回 HTTP $status：${text.take(300)}")
                    }
                    val parsed: Any? = if (text.isBlank()) null else {
                        runCatching { objectMapper.readValue(text, Any::class.java) }.getOrNull() ?: text
                    }
                    val outVar = config.path("outputVar").asText().ifBlank { "apiData" }
                    vars[outVar] = parsed
                    last = parsed
                    logs += "接口调用完成：$method ${uri.host}${uri.path} → HTTP $status"
                }
                "delay" -> {
                    val seconds = config.path("seconds").asInt(1).coerceIn(0, 10)
                    Thread.sleep(seconds * 1000L)
                }
                else -> throw IllegalStateException("未知节点类型：$type")
            }
            if (steps > 0 && currentId.isEmpty()) break
            if (jump != null) {
                currentId = jump
                continue
            }
            if (!(type == "condition" && currentId.isEmpty())) {
                val idx = order.indexOf(currentId)
                currentId = if (idx >= 0 && idx + 1 < order.size) order[idx + 1] else ""
            }
        }
        return mapOf(
            "logs" to logs,
            "vars" to vars,
            "last" to last
        )
    }

    /**
     * 解析筛选条件树：顶层 conditions（filters）+ 条件组（filterGroups）按 filterLogic 组合，
     * 组内条件按组自身 logic 组合；留空的条件整体忽略。
     */
    private fun resolveFilterTree(
        config: JsonNode,
        inputs: Map<String, Any?>,
        vars: Map<String, Any?>
    ): AutomationFilterExpr? {
        val items = mutableListOf<AutomationFilterExpr>()
        config.path("filters").takeIf { it.isArray }?.forEach { f ->
            resolveLeaf(f, inputs, vars)?.let { items += AutomationFilterLeaf(it) }
        }
        config.path("filterGroups").takeIf { it.isArray }?.forEach { g ->
            val children = mutableListOf<AutomationFilterExpr>()
            g.path("conditions").takeIf { it.isArray }?.forEach { f ->
                resolveLeaf(f, inputs, vars)?.let { children += AutomationFilterLeaf(it) }
            }
            if (children.isNotEmpty()) {
                items += AutomationFilterGroup(normalizeLogic(g.path("logic").asText("AND")), children)
            }
        }
        return when {
            items.isEmpty() -> null
            items.size == 1 -> items.first()
            else -> AutomationFilterGroup(normalizeLogic(config.path("filterLogic").asText("AND")), items)
        }
    }

    private fun normalizeLogic(raw: String): String = if (raw.equals("OR", ignoreCase = true)) "OR" else "AND"

    private fun resolveLeaf(
        f: JsonNode,
        inputs: Map<String, Any?>,
        vars: Map<String, Any?>
    ): AutomationFilterCondition? {
        val mode = f.path("mode").asText("fixed")
        val raw: Any? = when (mode) {
            "input" -> {
                val key = f.path("inputKey").asText()
                if (key.isBlank()) null else inputs[key]
            }
            "script" -> {
                val code = f.path("code").asText()
                if (code.isBlank()) null
                else jsEngine.evalValue(code, inputs + mapOf("vars" to vars), 3000)
            }
            else -> f.path("value").let {
                if (it.isMissingNode || it.isNull) null
                else objectMapper.convertValue(it, Any::class.java)
            }
        }
        val blank = raw == null || (raw is String && raw.isBlank()) ||
            (raw is Collection<*> && raw.isEmpty())
        if (blank) return null
        return AutomationFilterCondition(
            field = f.path("field").asText(),
            op = f.path("op").asText("eq"),
            value = raw
        )
    }

    private fun truthy(value: Any?): Boolean = when (value) {
        null -> false
        is Boolean -> value
        is Number -> value.toDouble() != 0.0
        is String -> value.isNotBlank() && value != "false" && value != "0"
        is Collection<*> -> value.isNotEmpty()
        is Map<*, *> -> value.isNotEmpty()
        else -> true
    }

    private fun parseRecipients(node: JsonNode): List<String> = when {
        node.isArray -> node.map { it.asText() }
        node.isTextual -> node.asText().split(',', '，', ';', '；', '\n')
        else -> emptyList()
    }.map { it.trim() }.filter { it.isNotEmpty() }

    private fun renderTemplate(text: String, vars: Map<String, Any?>): String {
        if (!text.contains("{{")) return text
        return Regex("\\{\\{(\\w+)}}").replace(text) { m ->
            when (val v = vars[m.groupValues[1]]) {
                null -> ""
                is String -> v
                is Collection<*> -> "共 ${v.size} 条"
                else -> objectMapper.writeValueAsString(v)
            }
        }
    }

    private data class ExportColumn(val key: String, val label: String, val expr: String)

    private fun parseExportColumns(node: JsonNode): List<ExportColumn> {
        if (!node.isArray) return emptyList()
        return node.mapIndexedNotNull { index, col ->
            val rawKey = col.path("key").asText("")
            val expr = col.path("expr").asText("")
            if (rawKey.isBlank() && expr.isBlank()) return@mapIndexedNotNull null
            val key = rawKey.ifBlank { "col${index + 1}" }
            val label = col.path("label").asText("").ifBlank { key }
            ExportColumn(key, label, expr)
        }
    }

    private fun buildCsv(
        rows: List<Map<String, Any?>>,
        columns: List<ExportColumn>,
        computed: List<Map<String, Any?>>?
    ): String {
        val cols = columns.ifEmpty {
            (rows.firstOrNull()?.keys ?: emptySet()).map { ExportColumn(it, it, "") }
        }
        val sb = StringBuilder("\uFEFF")
        sb.append(cols.joinToString(",") { escapeCsv(it.label) }).append("\r\n")
        rows.forEachIndexed { index, row ->
            sb.append(cols.joinToString(",") { col ->
                val value = if (col.expr.isNotBlank() && computed != null) {
                    computed.getOrNull(index)?.get(col.key)
                } else {
                    row[col.key]
                }
                escapeCsv(formatCell(value))
            }).append("\r\n")
        }
        return sb.toString()
    }

    private fun formatCell(value: Any?): String = when (value) {
        null -> ""
        is java.math.BigDecimal -> value.stripTrailingZeros().toPlainString()
        is Double -> if (value == Math.floor(value) && !value.isInfinite() && kotlin.math.abs(value) < 1e15) {
            value.toLong().toString()
        } else {
            value.toString()
        }
        is Float -> formatCell(value.toDouble())
        else -> value.toString()
    }

    private fun buildExcel(
        rows: List<Map<String, Any?>>,
        columns: List<ExportColumn>,
        computed: List<Map<String, Any?>>?,
        xlsx: Boolean
    ): ByteArray {
        val cols = columns.ifEmpty {
            (rows.firstOrNull()?.keys ?: emptySet()).map { ExportColumn(it, it, "") }
        }
        val workbook: Workbook = if (xlsx) XSSFWorkbook() else HSSFWorkbook()
        return workbook.use { wb ->
            val sheet = wb.createSheet("报表")
            val header = sheet.createRow(0)
            cols.forEachIndexed { i, col -> header.createCell(i).setCellValue(col.label) }
            rows.forEachIndexed { index, row ->
                val excelRow = sheet.createRow(index + 1)
                cols.forEachIndexed { i, col ->
                    val value = if (col.expr.isNotBlank() && computed != null) {
                        computed.getOrNull(index)?.get(col.key)
                    } else {
                        row[col.key]
                    }
                    val cell = excelRow.createCell(i)
                    when (value) {
                        null -> {}
                        is Boolean -> cell.setCellValue(value)
                        is Number -> cell.setCellValue((value as Number).toDouble())
                        else -> cell.setCellValue(formatCell(value))
                    }
                }
            }
            cols.indices.forEach { i -> sheet.setColumnWidth(i, 16 * 256) }
            val out = ByteArrayOutputStream()
            wb.write(out)
            out.toByteArray()
        }
    }

    /** API 节点模板：{{参数}} 依次取 vars、运行时输入；{{params}} 代表整个运行时输入对象 */
    private fun renderApiTemplate(text: String, inputs: Map<String, Any?>, vars: Map<String, Any?>): String {
        if (!text.contains("{{")) return text
        return Regex("\\{\\{(\\w+)}}").replace(text) { m ->
            val key = m.groupValues[1]
            val value = if (key == "params") inputs else vars[key] ?: inputs[key]
            when (value) {
                null -> ""
                is String -> value
                is Collection<*> -> "共 ${value.size} 条"
                else -> objectMapper.writeValueAsString(value)
            }
        }
    }

    private fun escapeCsv(value: String): String =
        if (value.contains(',') || value.contains('"') || value.contains('\n') || value.contains('\r')) {
            "\"${value.replace("\"", "\"\"")}\""
        } else value
}
