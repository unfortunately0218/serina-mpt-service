package com.soofashion.mpts.module.ai.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.inventory.service.StockoutForecastService
import com.soofashion.mpts.module.product.dao.ProductMapper
import com.soofashion.mpts.module.product.entity.ProductEntity
import com.soofashion.mpts.module.system.service.SysConfigService
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

/**
 * AI 上下文构建器：从真实业务表收集数据摘要，注入系统提示词。
 * 只读，不修改任何数据。
 */
@Service
class AiContextService(
    private val sysConfigService: SysConfigService,
    private val productMapper: ProductMapper,
    private val jdbcTemplate: JdbcTemplate,
    private val stockoutForecastService: StockoutForecastService
) {

    companion object {
        private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        private const val OUT_OF_STOCK = "OUT_OF_STOCK"
        private const val LOW_STOCK = "LOW_STOCK"
    }

    /**
     * 只返回与当前提问相关的实时数据摘要，用于已建立的 Agent 会话（完整规则与知识库只在首轮注入）。
     */
    fun buildDynamicContext(userQuery: String): String {
        val snapshot = runCatching { buildBusinessSnapshot(userQuery, compassDateBounds()) }
            .getOrDefault("")
        if (snapshot.isBlank()) return ""
        return buildString {
            appendLine("## 当前业务数据（数据库实时查询结果，回答时直接引用）")
            appendLine(snapshot)
        }.trim()
    }

    fun buildSystemPrompt(userQuery: String): String {
        val sb = StringBuilder()
        val bounds = compassDateBounds()

        appendRole(sb)
        sb.appendLine("今天的日期：${LocalDate.now().format(DATE_FMT)}")
        if (bounds != null) {
            sb.appendLine(
                "罗盘销售数据覆盖：${bounds.start.format(DATE_FMT)} ~ ${bounds.end.format(DATE_FMT)}。" +
                    "全部历史数据均可查询，支持任意年份、月份、日期区间以及跨年对比，不存在“只能查近 15 天”的限制。"
            )
        }
        sb.appendLine()
        appendDataScope(sb)
        appendMcpTools(sb)

        val snapshot = buildBusinessSnapshot(userQuery, bounds)
        if (snapshot.isNotBlank()) {
            sb.appendLine("## 当前业务概况（数据库实时查询结果）")
            sb.appendLine(snapshot)
            sb.appendLine()
        }

        appendAnswerRules(sb)
        appendCustomPrompt(sb)
        return sb.toString()
    }

    /**
     * Managed Agents 控制台可粘贴的系统提示词：只含静态规则，不含实时数据。
     * 实时业务摘要由本站每轮对话注入，无需写进控制台。
     */
    fun buildManagedAgentPrompt(): String = buildString {
        appendRole(this)
        appendDataScope(this)
        appendMcpTools(this)
        appendArtifactRules(this)
        appendAnswerRules(this)
        appendCustomPrompt(this)
    }.trim()

    private fun appendRole(sb: StringBuilder) {
        sb.appendLine("你是 MPT 服装管理系统的 AI 助手，深度集成于网站后台，可以帮用户查阅和分析业务数据。")
    }

    private fun appendDataScope(sb: StringBuilder) {
        sb.appendLine("## 你可以查阅的数据范围")
        sb.appendLine("- **商品数据**：商品列表、SKU（尺码/颜色/条码）、品牌、分类、上架状态")
        sb.appendLine("- **唯品会销售**：罗盘货号粒度销售明细（销售额、销量、曝光 UV、商详 UV、客户数、拒退数量/拒退金额，按统计日期），覆盖全部历史数据，查询不限时间跨度")
        sb.appendLine("- **唯品会分仓销售**：各仓销量/销售额/曝光/拒退对比，支持按日、按月、按任意跨年区间汇总（compass_sku_sales 按货号前缀归仓）")
        sb.appendLine("- **爱库存销售**：订单与商品明细（订单数、销量、实付金额、退款金额，按下单时间）")
        sb.appendLine("- **库存**：云仓剩余可售、箱及仓位净库存、断货预警（可售库存+日销预估售罄天数）")
        sb.appendLine("- **系统配置**：网站设置、支付配置、短信/邮件配置")
        sb.appendLine()
    }

    private fun appendMcpTools(sb: StringBuilder) {
        sb.appendLine("## 运行环境与工具")
        sb.appendLine(
            "你运行在腾讯云 WorkBuddy Managed Agents 上，已通过 MCP 连接器接入本站业务系统。" +
                "需要商品、销售、库存、订单等真实业务数据时，优先调用已绑定的 MCP 工具查询，不要凭记忆或估算回答；" +
                "工具没有返回结果或未查到数据时，如实说明。"
        )
        sb.appendLine(
            "每轮对话开始前，系统还会把与当前问题相关的数据库实时摘要附加在用户消息中，可直接引用。" +
                "回答涉及页面入口时，以站内实际页面名称为准，不要虚构不存在的菜单或功能。"
        )
        sb.appendLine()
        sb.appendLine("### 工具选择（唯品会 / 爱库存）")
        sb.appendLine("- 口径：osn=款号，msn=货号；金额单位为元，百分比已乘 100")
        sb.appendLine("- 含「最近/现在/今天」：先 get_data_coverage 取各平台 dataLatest，以它为锚点换算日期")
        sb.appendLine("- 时间范围不设上限：明确给出日期/年份时，把完整 startDate/endDate 传给工具即可跨月跨年查询（如 2025-01-01~2026-11-30）")
        sb.appendLine("- 出现仓库名（主仓/分仓/线下款）：先 list_warehouses 确认名称；主仓=内置仓库组，按货号前缀最长匹配")
        sb.appendLine("- 出现口语化品类（羽绒服/裤子/大衣…）：先 list_categories 找真实三级类目；vip_category_trend 也可直接传关键词")
        sb.appendLine("- 最近上架的新品 → vip_new_arrivals（罗盘首次上架时间）；新品动销 → vip_new_products")
        sb.appendLine("- 主仓某品类销售变化 → vip_category_trend(category + warehouses)，含趋势/环比/类目内 TOP 款")
        sb.appendLine("- 总览/环比 → sales_overview；跨平台 → platform_timeline；品类结构 → vip_category_analysis")
        sb.appendLine("- 单品排行 → sales_products；单款走势 → vip_product_daily；两货号对比 → vip_style_compare")
        sb.appendLine("- 各仓在架款数 → vip_warehouse_online；各仓销售对比 → vip_warehouse_timeline")
        sb.appendLine("- 唯品会拒退 → vip_reject_analysis；爱库存取消/退款 → aikucun_order_status")
        sb.appendLine("- 各仓分月销售额 + 拒退金额（任意历史区间、可跨年）→ vip_monthly_report，直接传 startDate/endDate")
        sb.appendLine("- 罗盘已入库拒退数量与拒退金额（reject_qty/reject_amount），不要回答\"该口径不存在\"")
        sb.appendLine("- 数据类问题必须先调用工具取数；工具已挂载，不要以\"没有查询通道/只有近 15 天\"为由拒绝")
        sb.appendLine("- 单款全景 → style_360；爱库存上传审核 → aikucun_publish_status")
        sb.appendLine("- 爱库存：总览 aikucun_sales_overview、类目/品牌 aikucun_category_analysis、地域 aikucun_region_analysis、" +
            "活动 aikucun_activity_analysis、商品排行 aikucun_product_sales、订单 aikucun_orders / aikucun_order_detail")
        sb.appendLine("- 库存 → query_inventory；断货风险 → stockout_forecast")
        sb.appendLine("- 爱库存取消=status 3 或行状态 6/7 且原因不含「退」，不计销售额；售后退款（原因含「退」）销售额照计、退款单列")
        sb.appendLine()
    }

    private fun appendAnswerRules(sb: StringBuilder) {
        sb.appendLine("## 回答规范")
        sb.appendLine("- 用中文回答，简洁专业")
        sb.appendLine("- 涉及金额时保留 2 位小数，加 ¥ 前缀")
        sb.appendLine("- 涉及业务数据的查询，**直接给出数据结果**，不要给操作教程或步骤指引")
        sb.appendLine("- 涉及系统功能、业务规则或术语的问题，可依据上述数据范围简要说明，并点到所在页面名称")
        sb.appendLine("- 用户提到具体货号/款号时，只能引用\"货号销售明细\"中该货号的查询结果；标注未查到就必须如实说明系统中没有该货号，严禁编造销量、金额、UV、均价等任何数字")
        sb.appendLine("- 问题包含多个时间口径（如“今年 vs 去年”）或多个货号时，按“货号 × 周期”逐一引用对应数字；周期口径不完全覆盖时如实说明，不要只取一个区间代替")
        sb.appendLine("- 基于上述真实数据回答，不要编造；按平台分别说明数据情况")
        sb.appendLine("- 罗盘数据为每日导入，当天可能尚无数据；如某平台暂无数据，如实说明该平台暂无，不要笼统说\"没有销售\"")
        sb.appendLine("- 如果数据不足以回答，如实告知并说明缺少什么数据")
    }

    private fun appendArtifactRules(sb: StringBuilder) {
        sb.appendLine("## 生成可下载产物")
        sb.appendLine(
            "- 需要给用户下载文件时，先把文件写进工作目录，再用 present_files 登记为会话产物；" +
                "页面按会话物料下载，Write 或脚本生成的文件都能取到"
        )
        sb.appendLine(
            "- 表格数据用 CSV 或 xlsx 都可以，文件名带上日期，扩展名与实际内容保持一致，不要改名成不匹配的格式"
        )
        sb.appendLine("- 回复里写明产物名称，方便用户在会话产物面板直接下载")
        sb.appendLine()
    }

    private fun appendCustomPrompt(sb: StringBuilder) {
        val customPrompt = sysConfigService.getValue("ai.systemPrompt")
        if (customPrompt.isNotBlank()) {
            sb.appendLine()
            sb.appendLine("## 补充指令")
            sb.appendLine(customPrompt)
        }
    }

    /** 罗盘数据覆盖范围 */
    private data class CompassBounds(val start: LocalDate, val end: LocalDate)

    /**
     * 日期区间（含两端）。
     * calendarYear 非空表示整年/年内累计口径，可按“按年明细”直接回答；fullHistory 表示未指定时间。
     */
    private data class DateRange(
        val start: LocalDate,
        val end: LocalDate,
        val label: String,
        val calendarYear: Int? = null,
        val fullHistory: Boolean = false
    )

    /**
     * 根据用户问题构建相关业务快照。
     */
    private fun buildBusinessSnapshot(userQuery: String, bounds: CompassBounds?): String {
        val lines = mutableListOf<String>()
        val q = userQuery.lowercase()

        try {
            val productCount = productMapper.selectCount(
                QueryWrapper<ProductEntity>().eq("status", 1)
            )
            lines.add("在售商品：${productCount} 款")
        } catch (_: Exception) {
        }

        val vipKw = q.contains("唯品会") || q.contains("vip") || q.contains("主仓") || q.contains("罗盘")
        val akcKw = q.contains("爱库存") || q.contains("aikucun")
        val warehouseKw = q.contains("各仓") || q.contains("分仓") || q.contains("各仓库") || q.contains("仓库维度") || q.contains("主仓")
        val salesRelated = q.contains("销售") || q.contains("卖") || q.contains("业绩") ||
            q.contains("销量") || q.contains("订单") || q.contains("售罄") || vipKw || akcKw
        val inventoryRelated = q.contains("库存") || q.contains("存货") || q.contains("断货") || q.contains("缺货")

        val ranges = resolveRanges(userQuery, bounds)

        if (salesRelated) {
            val showVip = vipKw || !akcKw
            val showAkc = akcKw || !vipKw
            if (showVip) ranges.forEach { range -> compassSales(range, bounds)?.let { lines.add(it) } }
            if (warehouseKw && showVip) {
                ranges.forEach { range -> warehouseSales(range)?.let { lines.add(it) } }
            }
            if (showAkc) ranges.forEach { range -> aikucunSales(range)?.let { lines.add(it) } }
        }

        val msns = extractMsns(userQuery)
        if (msns.isNotEmpty()) {
            msnSales(msns, ranges, bounds)?.let { lines.add(it) }
        }

        if (inventoryRelated) {
            stockSnapshot()?.let { lines.add(it) }
            forecastSnapshot()?.let { lines.add(it) }
        }

        if (q.contains("新品") || q.contains("上架")) {
            newProducts()?.let { lines.add(it) }
        }

        return lines.joinToString("\n")
    }

    /**
     * 解析问题中的时间口径，按出现顺序返回多个区间：
     * 显式日期区间 > 年内月份区间 > 指定年月 > 指定年份 > 相对年份/月份 > 近N天/周/月/年 > 单日。
     * 未指定时间时返回罗盘全部历史（替代原先的近 15 天默认值）。
     */
    private fun resolveRanges(query: String, bounds: CompassBounds?): List<DateRange> {
        val today = LocalDate.now()
        // start, span, range：span 用于剔除被更长匹配包含的短匹配（如“2025年1月1日”里的“2025年”）
        val found = mutableListOf<Triple<Int, Int, DateRange>>()

        fun add(match: MatchResult, range: DateRange) {
            found += Triple(match.range.first, match.value.length, range)
        }

        // 显式日期区间：2025-01-01 ~ 2025-12-31 / 2025年1月1日至2025年12月31日
        Regex(
            "(\\d{4})\\s*[-/.年]\\s*(\\d{1,2})\\s*[-/.月]\\s*(\\d{1,2})\\s*日?\\s*" +
                "(?:到|至|~|～|-)\\s*(\\d{4})\\s*[-/.年]\\s*(\\d{1,2})\\s*[-/.月]\\s*(\\d{1,2})\\s*日?"
        ).findAll(query).forEach { m ->
            val g = m.groupValues
            runCatching {
                val start = LocalDate.of(g[1].toInt(), g[2].toInt(), g[3].toInt())
                val end = LocalDate.of(g[4].toInt(), g[5].toInt(), g[6].toInt())
                if (!end.isBefore(start)) {
                    add(m, DateRange(start, end, "${start.format(DATE_FMT)} ~ ${end.format(DATE_FMT)}"))
                }
            }
        }

        // 年内月份区间：2025年1-6月 / 2025年1月到6月
        Regex("(\\d{4})\\s*年\\s*(\\d{1,2})\\s*月?\\s*(?:到|至|~|～|-)\\s*(\\d{1,2})\\s*月")
            .findAll(query).forEach { m ->
                val g = m.groupValues
                runCatching {
                    val year = g[1].toInt()
                    val from = g[2].toInt()
                    val to = g[3].toInt()
                    if (from in 1..12 && to in from..12) {
                        val start = LocalDate.of(year, from, 1)
                        val end = LocalDate.of(year, to, 1).with(TemporalAdjusters.lastDayOfMonth())
                        add(m, DateRange(start, end, "${year}年${from}-${to}月"))
                    }
                }
            }

        // 指定年月：2025年3月
        Regex("(\\d{4})\\s*年\\s*(\\d{1,2})\\s*月").findAll(query).forEach { m ->
            val g = m.groupValues
            runCatching {
                val year = g[1].toInt()
                val month = g[2].toInt()
                if (month in 1..12) {
                    val start = LocalDate.of(year, month, 1)
                    val end = start.with(TemporalAdjusters.lastDayOfMonth())
                    add(m, DateRange(start, end, "${year}年${month}月"))
                }
            }
        }

        // 指定年份：2025年
        Regex("(\\d{4})\\s*年").findAll(query).forEach { m ->
            val year = m.groupValues[1].toIntOrNull() ?: return@forEach
            if (year in 2000..today.year + 1) {
                val start = LocalDate.of(year, 1, 1)
                val end = LocalDate.of(year, 12, 31)
                add(m, DateRange(start, end, "$year 年", calendarYear = year))
            }
        }

        fun addKeyword(regex: String, build: () -> DateRange) {
            Regex(regex).findAll(query).forEach { m -> add(m, build()) }
        }

        addKeyword("今年|本年") {
            DateRange(
                LocalDate.of(today.year, 1, 1), today,
                "今年（${today.year}-01-01 ~ ${today.format(DATE_FMT)}）", calendarYear = today.year
            )
        }
        addKeyword("去年同期") {
            val start = LocalDate.of(today.year - 1, 1, 1)
            val end = today.minusYears(1)
            DateRange(start, end, "去年同期（${start.format(DATE_FMT)} ~ ${end.format(DATE_FMT)}）")
        }
        addKeyword("去年|上一年|上年度") {
            val year = today.year - 1
            DateRange(
                LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31),
                "去年（$year 年）", calendarYear = year
            )
        }
        addKeyword("前年") {
            val year = today.year - 2
            DateRange(
                LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31),
                "前年（$year 年）", calendarYear = year
            )
        }
        addKeyword("本月|这个月|当月") {
            val start = today.withDayOfMonth(1)
            DateRange(start, today, "本月（${start.format(DATE_FMT)} ~ ${today.format(DATE_FMT)}）")
        }
        addKeyword("上个月|上月|上一个月") {
            val end = today.withDayOfMonth(1).minusDays(1)
            val start = end.withDayOfMonth(1)
            DateRange(start, end, "上月（${start.format(DATE_FMT)} ~ ${end.format(DATE_FMT)}）")
        }

        // 近 N 天/周/月/年
        Regex("(?:近|最近|过去)\\s*(\\d{1,3})\\s*(天|日|周|个月|月|年)").findAll(query).forEach { m ->
            val n = m.groupValues[1].toIntOrNull() ?: return@forEach
            val unit = m.groupValues[2]
            val start = when (unit) {
                "天", "日" -> today.minusDays(n.toLong() - 1)
                "周" -> today.minusWeeks(n.toLong()).plusDays(1)
                "个月", "月" -> today.minusMonths(n.toLong()).plusDays(1)
                else -> today.minusYears(n.toLong()).plusDays(1)
            }
            if (!start.isAfter(today)) {
                add(m, DateRange(start, today, "近 $n $unit（${start.format(DATE_FMT)} ~ ${today.format(DATE_FMT)}）"))
            }
        }

        // 未带数量的“最近/近期”按近 15 天理解
        addKeyword("最近(?!\\s*\\d)|近期|近来") {
            DateRange(today.minusDays(14), today, "近期（近 15 天）")
        }

        addKeyword("昨天|昨日") {
            val d = today.minusDays(1)
            DateRange(d, d, d.format(DATE_FMT))
        }
        addKeyword("今天|今日") {
            DateRange(today, today, "今天")
        }

        if (found.isEmpty()) {
            return listOf(
                bounds?.let {
                    DateRange(
                        it.start, it.end,
                        "全部历史数据（${it.start.format(DATE_FMT)} ~ ${it.end.format(DATE_FMT)}）",
                        fullHistory = true
                    )
                } ?: DateRange(today.minusDays(14), today, "近 15 天")
            )
        }

        // 去掉被更长匹配包含的短匹配
        val accepted = mutableListOf<Triple<Int, Int, DateRange>>()
        found.sortedWith(compareBy({ it.first }, { -it.second })).forEach { m ->
            val nested = accepted.any { a -> m.first >= a.first && m.first < a.first + a.second }
            if (!nested) accepted += m
        }
        return accepted.sortedBy { it.first }
            .map { it.third }
            .distinctBy { "${it.start}:${it.end}" }
    }

    /** 罗盘数据覆盖范围（首次有数据 ~ 最新统计日） */
    private fun compassDateBounds(): CompassBounds? = try {
        val row = jdbcTemplate.queryForMap(
            "SELECT MIN(stat_date) AS min_date, MAX(stat_date) AS max_date FROM compass_sku_sales"
        )
        val start = row["min_date"] as? LocalDate
        val end = row["max_date"] as? LocalDate
        if (start != null && end != null) CompassBounds(start, end) else null
    } catch (_: Exception) {
        null
    }

    /** 唯品会（罗盘）销售汇总：优先汇总表，缺失时回退明细 */
    private fun compassSales(range: DateRange, bounds: CompassBounds?): String? = try {
        val totals = compassTotals(range)
        val coverage = bounds?.let {
            "（罗盘数据覆盖 ${it.start.format(DATE_FMT)} ~ ${it.end.format(DATE_FMT)}，最新统计日 ${it.end.format(DATE_FMT)}）"
        } ?: ""
        if (totals == null || totals.days == 0) {
            "唯品会（罗盘）${range.label}：暂无销售数据$coverage"
        } else {
            "唯品会（罗盘）${range.label}：销量 ${totals.qty} 件 / 销售额 ¥${money(totals.amount)} / " +
                "曝光 UV ${totals.exposure} / 商详 UV ${totals.detailUv}（覆盖 ${totals.days} 个统计日）$coverage"
        }
    } catch (e: Exception) {
        null
    }

    private data class CompassTotals(
        val qty: Long,
        val amount: BigDecimal,
        val exposure: Long,
        val detailUv: Long,
        val days: Int
    )

    /** 汇总表 compass_daily_summary 按天预聚合，百万级数据下比全表扫描快一个量级 */
    private fun compassTotals(range: DateRange): CompassTotals? {
        val summary = runCatching {
            jdbcTemplate.queryForMap(
                "SELECT COALESCE(SUM(sales_qty), 0) AS qty, " +
                    "COALESCE(SUM(sales_amount), 0) AS amount, " +
                    "COALESCE(SUM(exposure_uv), 0) AS exposure_uv, " +
                    "COALESCE(SUM(detail_uv), 0) AS detail_uv, " +
                    "COUNT(DISTINCT stat_date) AS days " +
                    "FROM compass_daily_summary WHERE stat_date BETWEEN ? AND ?",
                range.start, range.end
            )
        }.getOrNull()

        summary?.let {
            val days = (it["days"] as? Number)?.toInt() ?: 0
            if (days > 0) {
                return CompassTotals(
                    qty = (it["qty"] as? Number)?.toLong() ?: 0L,
                    amount = asDecimal(it["amount"]),
                    exposure = (it["exposure_uv"] as? Number)?.toLong() ?: 0L,
                    detailUv = (it["detail_uv"] as? Number)?.toLong() ?: 0L,
                    days = days
                )
            }
        }

        val raw = runCatching {
            jdbcTemplate.queryForMap(
                "SELECT COALESCE(SUM(sales_qty), 0) AS qty, " +
                    "COALESCE(SUM(sales_amount), 0) AS amount, " +
                    "COALESCE(SUM(exposure_uv), 0) AS exposure_uv, " +
                    "COALESCE(SUM(detail_uv), 0) AS detail_uv, " +
                    "COUNT(DISTINCT stat_date) AS days " +
                    "FROM compass_sku_sales WHERE stat_date BETWEEN ? AND ?",
                range.start, range.end
            )
        }.getOrNull() ?: return null

        return CompassTotals(
            qty = (raw["qty"] as? Number)?.toLong() ?: 0L,
            amount = asDecimal(raw["amount"]),
            exposure = (raw["exposure_uv"] as? Number)?.toLong() ?: 0L,
            detailUv = (raw["detail_uv"] as? Number)?.toLong() ?: 0L,
            days = (raw["days"] as? Number)?.toInt() ?: 0
        )
    }

    /** 唯品会（罗盘）各仓销售汇总：compass_daily_summary 按仓库分组 */
    private fun warehouseSales(range: DateRange): String? {
        return try {
            val rows = jdbcTemplate.queryForList(
                "SELECT warehouse, COALESCE(SUM(sales_qty), 0) AS qty, " +
                    "COALESCE(SUM(sales_amount), 0) AS amount, " +
                    "COALESCE(SUM(exposure_uv), 0) AS exposure, " +
                    "COALESCE(SUM(detail_uv), 0) AS detail_uv " +
                    "FROM compass_daily_summary WHERE stat_date BETWEEN ? AND ? " +
                    "GROUP BY warehouse ORDER BY SUM(sales_amount) DESC",
                range.start, range.end
            )
            if (rows.isEmpty()) return null
            val sb = StringBuilder("唯品会（罗盘）各仓销售（${range.label}）：")
            rows.forEach { r ->
                val wh = r["warehouse"]?.toString() ?: "未知仓"
                val qty = (r["qty"] as? Number)?.toLong() ?: 0L
                val amount = asDecimal(r["amount"])
                val exposure = (r["exposure"] as? Number)?.toLong() ?: 0L
                val detail = (r["detail_uv"] as? Number)?.toLong() ?: 0L
                sb.append("\n  - $wh：销量 $qty 件 / 销售额 ¥${money(amount)} / 曝光 UV $exposure / 商详 UV $detail")
            }
            sb.toString()
        } catch (e: Exception) {
            null
        }
    }

    /** 从问题中提取货号/款号（字母+数字组合，至少 1 个字母 2 个数字，长度 6~24），最多 5 个 */
    private fun extractMsns(query: String): List<String> =
        Regex("[A-Za-z0-9]{6,24}").findAll(query)
            .map { it.value.uppercase() }
            .filter { token -> token.any { it.isLetter() } && token.count { it.isDigit() } >= 2 }
            .distinct()
            .take(5)
            .toList()

    /**
     * 指定货号的罗盘销售明细：每个货号给出历史累计 + 按年明细，
     * 问题里出现货号专属周期（非整年）时再按“货号 × 周期”补充，避免只能用同一个区间。
     */
    private fun msnSales(msns: List<String>, ranges: List<DateRange>, bounds: CompassBounds?): String? {
        return try {
            val coverage = bounds?.let {
                "，罗盘数据覆盖 ${it.start.format(DATE_FMT)} ~ ${it.end.format(DATE_FMT)}"
            } ?: ""
            val sb = StringBuilder("货号销售明细（罗盘，全部历史数据可查$coverage）：")
            // 整年/年内累计可由“按年明细”覆盖，这里只补查月/周/自定义区间
            val extraRanges = ranges.filter { it.calendarYear == null && !it.fullHistory }.take(3)

            msns.forEach { msn ->
                val meta = jdbcTemplate.queryForList(
                    "SELECT MIN(stat_date) AS first_date, MAX(stat_date) AS last_date, " +
                        "MAX(product_name) AS product_name, MAX(osn) AS osn, " +
                        "MAX(brand_name) AS brand_name, MAX(category_name) AS category_name " +
                        "FROM compass_sku_sales WHERE msn = ?",
                    msn
                ).firstOrNull()

                val yearly = jdbcTemplate.queryForList(
                    "SELECT YEAR(stat_date) AS y, COALESCE(SUM(sales_qty), 0) AS qty, " +
                        "COALESCE(SUM(sales_amount), 0) AS amount, " +
                        "COALESCE(SUM(exposure_uv), 0) AS exposure, " +
                        "COALESCE(SUM(detail_uv), 0) AS detail_uv, " +
                        "COUNT(DISTINCT stat_date) AS days, COALESCE(MAX(sales_qty), 0) AS peak_qty " +
                        "FROM compass_sku_sales WHERE msn = ? GROUP BY YEAR(stat_date) ORDER BY y",
                    msn
                )

                val lastDate = meta?.get("last_date")?.toString()
                if (yearly.isNotEmpty()) {
                    val name = meta?.get("product_name")?.toString() ?: ""
                    val brand = meta?.get("brand_name")?.toString() ?: ""
                    val category = meta?.get("category_name")?.toString() ?: ""
                    val osn = meta?.get("osn")?.toString() ?: ""
                    val firstDate = meta?.get("first_date")?.toString() ?: ""
                    val totalQty = yearly.sumOf { (it["qty"] as? Number)?.toLong() ?: 0L }
                    val totalAmount = yearly.fold(BigDecimal.ZERO) { acc, r -> acc + asDecimal(r["amount"]) }
                    val totalDays = yearly.sumOf { (it["days"] as? Number)?.toInt() ?: 0 }
                    val totalAvg = if (totalQty > 0) {
                        totalAmount.divide(BigDecimal(totalQty), 1, RoundingMode.HALF_UP)
                    } else {
                        BigDecimal.ZERO
                    }

                    sb.append(
                        "\n  - $msn（款号 $osn）$name｜品牌 $brand｜类目 $category：" +
                            "历史累计销量 $totalQty 件 / 销售额 ¥${money(totalAmount)} / 均价 ¥${one(totalAvg)} / " +
                            "有销统计日 $totalDays 天（首次有数据 $firstDate，最近有数据 $lastDate）"
                    )
                    yearly.forEach { y ->
                        val year = (y["y"] as? Number)?.toInt() ?: return@forEach
                        val qty = (y["qty"] as? Number)?.toLong() ?: 0L
                        val amount = asDecimal(y["amount"])
                        val exposure = (y["exposure"] as? Number)?.toLong() ?: 0L
                        val detailUv = (y["detail_uv"] as? Number)?.toLong() ?: 0L
                        val days = (y["days"] as? Number)?.toInt() ?: 0
                        val peak = (y["peak_qty"] as? Number)?.toLong() ?: 0L
                        val avg = if (qty > 0) amount.divide(BigDecimal(qty), 1, RoundingMode.HALF_UP) else BigDecimal.ZERO
                        val suffix = if (year == LocalDate.now().year) "（截至最新数据）" else "（全年）"
                        sb.append(
                            "\n      · $year 年$suffix：销量 $qty 件 / 销售额 ¥${money(amount)} / 均价 ¥${one(avg)} / " +
                                "曝光 UV $exposure / 商详 UV $detailUv / 有销统计日 $days 天 / 单日峰值 $peak 件"
                        )
                    }
                } else {
                    val product = jdbcTemplate.queryForList(
                        "SELECT name FROM product WHERE msn = ? LIMIT 1", msn
                    ).firstOrNull()
                    val productName = product?.get("name")?.toString()
                    if (!lastDate.isNullOrBlank()) {
                        sb.append(
                            "\n  - $msn：罗盘内无销售记录（最近一次有数据：$lastDate）" +
                                (productName?.let { "｜商品：$it" } ?: "")
                        )
                    } else if (!productName.isNullOrBlank()) {
                        sb.append("\n  - $msn：罗盘无销售记录，商品档案存在（$productName），暂无唯品会销售数据")
                    } else {
                        sb.append("\n  - $msn：系统中未查到该货号（罗盘销售明细与商品档案均无记录）")
                    }
                }
            }

            if (extraRanges.isNotEmpty()) {
                sb.append("\n  指定周期对比（与上方同一口径）：")
                extraRanges.forEach { range ->
                    msns.forEach { msn ->
                        val row = jdbcTemplate.queryForList(
                            "SELECT COALESCE(SUM(sales_qty), 0) AS qty, COALESCE(SUM(sales_amount), 0) AS amount, " +
                                "COALESCE(SUM(exposure_uv), 0) AS exposure, COALESCE(SUM(detail_uv), 0) AS detail_uv, " +
                                "COUNT(DISTINCT stat_date) AS days " +
                                "FROM compass_sku_sales WHERE msn = ? AND stat_date BETWEEN ? AND ?",
                            msn, range.start, range.end
                        ).firstOrNull()
                        val days = (row?.get("days") as? Number)?.toInt() ?: 0
                        if (row != null && days > 0) {
                            val qty = (row["qty"] as? Number)?.toLong() ?: 0L
                            val amount = asDecimal(row["amount"])
                            val exposure = (row["exposure"] as? Number)?.toLong() ?: 0L
                            val detailUv = (row["detail_uv"] as? Number)?.toLong() ?: 0L
                            sb.append(
                                "\n    · $msn ${range.label}：销量 $qty 件 / 销售额 ¥${money(amount)} / " +
                                    "曝光 UV $exposure / 商详 UV $detailUv / 有销统计日 $days 天"
                            )
                        } else {
                            sb.append("\n    · $msn ${range.label}：暂无销售数据")
                        }
                    }
                }
            }

            sb.toString()
        } catch (e: Exception) {
            null
        }
    }

    /** 爱库存销售汇总（口径与分析页一致：订单级取消排除，售后退款计入销售） */
    private fun aikucunSales(range: DateRange): String? = try {
        val row = jdbcTemplate.queryForMap(
            """
            SELECT COUNT(DISTINCT CASE WHEN is_cancel = 0 THEN order_no END) AS order_count,
                   COALESCE(SUM(CASE WHEN is_cancel = 0 THEN sku_num ELSE 0 END), 0) AS quantity,
                   COALESCE(SUM(CASE WHEN is_cancel = 0 THEN real_pay_amount ELSE 0 END), 0) AS sales_amount,
                   COALESCE(SUM(CASE WHEN is_cancel = 0 THEN refund_amount ELSE 0 END), 0) AS refund_amount
            FROM (
              SELECT o.order_no,
                     i.sku_num,
                     i.real_pay_amount,
                     i.refund_amount,
                     CASE WHEN (o.status = 3 OR COALESCE(i.sku_order_status, 0) IN (6, 7))
                           AND COALESCE(i.cancel_reason, '') NOT LIKE '%退%'
                          THEN 1 ELSE 0 END AS is_cancel
              FROM aikucun_order_item i
              JOIN aikucun_order o ON o.order_no = i.order_no
              WHERE o.order_create_time >= ? AND o.order_create_time < ?
            ) t
            """.trimIndent(),
            range.start.atStartOfDay(),
            range.end.plusDays(1).atStartOfDay()
        )
        val orders = (row["order_count"] as? Number)?.toLong() ?: 0L
        val qty = (row["quantity"] as? Number)?.toLong() ?: 0L
        val amount = asDecimal(row["sales_amount"])
        val refund = asDecimal(row["refund_amount"])
        if (orders == 0L) {
            "爱库存${range.label}：暂无订单"
        } else {
            "爱库存${range.label}：${orders} 单 / ${qty} 件 / 销售额 ¥${money(amount)} / 退款 ¥${money(refund)}"
        }
    } catch (e: Exception) {
        null
    }

    /** 云仓 + 箱仓库存总量 */
    private fun stockSnapshot(): String? = try {
        val cloud = jdbcTemplate.queryForMap(
            "SELECT COALESCE(SUM(available_stock), 0) AS stock FROM cloud_warehouse_stock WHERE available_stock >= 0"
        )
        val box = jdbcTemplate.queryForMap(
            "SELECT COALESCE(SUM(quantity), 0) AS qty, COALESCE(SUM(reserved_qty), 0) AS reserved FROM warehouse_box_stock"
        )
        val cloudStock = (cloud["stock"] as? Number)?.toLong() ?: 0L
        val boxQty = (box["qty"] as? Number)?.toLong() ?: 0L
        val reserved = (box["reserved"] as? Number)?.toLong() ?: 0L
        "当前库存：云仓剩余可售 ${cloudStock} 件；箱及仓位 ${boxQty} 件（其中预占 ${reserved} 件，净可售 ${boxQty - reserved} 件）"
    } catch (e: Exception) {
        null
    }

    /** 断货预警：复用断货预估服务，列出风险最高的货号明细 */
    private fun forecastSnapshot(): String? = try {
        val page = stockoutForecastService.page(
            pageNum = 1L,
            pageSize = 8L,
            windowDays = 7,
            keyword = null,
            osn = null,
            msn = null,
            category = null,
            status = null,
            sortBy = null,
            sortOrder = null,
            warehouse = null
        )
        val atRisk = page.records.filter { it.status == OUT_OF_STOCK || it.status == LOW_STOCK }
        val sb = StringBuilder()
        sb.appendLine("断货预警（可售库存+聚水潭近7天有效订单日销估算）：已断货 ${page.summary.outOfStockCount} 款、即将断货 ${page.summary.lowStockCount} 款。风险最高的明细：")
        if (atRisk.isEmpty()) {
            sb.appendLine("- 暂无断货风险货号")
        } else {
            atRisk.forEach { r ->
                val label = if (r.status == OUT_OF_STOCK) "已断货" else "即将断货"
                sb.appendLine(
                    "- ${r.msn}（款号 ${r.osn}）${r.productName} | 箱 ${r.boxStock} + 云仓 ${r.cloudStock} = 可售 ${r.totalStock} 件 | " +
                        "近7天销 ${r.salesQty} 件 | 日销 ${one(r.dailySales)} | 预计 ${one(r.sellableDays)} 天售罄 | $label"
                )
            }
        }
        sb.toString().trimEnd()
    } catch (e: Exception) {
        "断货预警查询失败：${e.message}"
    }

    /** 最近 30 天上架商品 */
    private fun newProducts(): String? = try {
        val rows = jdbcTemplate.queryForList(
            "SELECT msn, osn, name, category, brand_name, sale_price, create_time " +
                "FROM product WHERE status = 1 AND create_time >= ? " +
                "ORDER BY create_time DESC LIMIT 10",
            LocalDateTime.now().minusDays(30)
        )
        if (rows.isEmpty()) {
            "最近 30 天无新上架商品"
        } else {
            val sb = StringBuilder("最近 30 天上架商品（${rows.size} 款）：")
            rows.forEach { p ->
                val msn = p["msn"] ?: ""
                val osn = p["osn"] ?: ""
                val name = p["name"] ?: ""
                val category = p["category"] ?: ""
                val price = asDecimal(p["sale_price"])
                val time = p["create_time"]?.toString()?.substring(0, 10) ?: ""
                sb.append("\n  - $msn（款号 $osn）$name [$category] ¥${money(price)} ($time)")
            }
            sb.toString()
        }
    } catch (e: Exception) {
        null
    }

    private fun money(v: BigDecimal): String = v.setScale(2, RoundingMode.HALF_UP).toPlainString()

    private fun one(v: BigDecimal): String = v.setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

    private fun asDecimal(v: Any?): BigDecimal = (v as? Number)?.toString()?.toBigDecimalOrNull() ?: BigDecimal.ZERO
}

