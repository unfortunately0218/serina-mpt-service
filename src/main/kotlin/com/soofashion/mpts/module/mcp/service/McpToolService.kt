package com.soofashion.mpts.module.mcp.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.aikucun.entity.AikucunOrderEntity
import com.soofashion.mpts.module.aikucun.entity.AikucunOrderItemEntity
import com.soofashion.mpts.module.aikucun.service.AikucunOrderService
import com.soofashion.mpts.module.aikucun.service.AikucunSalesAnalyticsService
import com.soofashion.mpts.module.compass.dto.CompassWarehouseOnlineMsnItem
import com.soofashion.mpts.module.compass.dto.CompassWarehouseTimelinePoint
import com.soofashion.mpts.module.compass.service.CompassAnalysisService
import com.soofashion.mpts.module.ecommerce.dto.PlatformTimelinePoint
import com.soofashion.mpts.module.ecommerce.service.PlatformTimelineService
import com.soofashion.mpts.module.inventory.service.BoxStockQueryService
import com.soofashion.mpts.module.inventory.service.CloudStockQueryService
import com.soofashion.mpts.module.inventory.service.StockoutForecastService
import com.soofashion.mpts.module.product.dao.ProductMapper
import com.soofashion.mpts.module.product.entity.ProductEntity
import com.soofashion.mpts.module.product.service.ProductService
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/**
 * MCP 工具注册与执行
 *
 * 全部为只读查询工具；访问鉴权由 McpController 按 Bearer 令牌统一完成。
 * 工具口径：osn=款号、msn=货号；金额单位元；唯品会按 stat_date，爱库存按 order_create_time。
 */
@Service
class McpToolService(
    private val productService: ProductService,
    private val productMapper: ProductMapper,
    private val boxStockQueryService: BoxStockQueryService,
    private val cloudStockQueryService: CloudStockQueryService,
    private val stockoutForecastService: StockoutForecastService,
    private val compassAnalysisService: CompassAnalysisService,
    private val platformTimelineService: PlatformTimelineService,
    private val aikucunOrderService: AikucunOrderService,
    private val aikucunSalesAnalyticsService: AikucunSalesAnalyticsService,
    private val mcpInsightsService: McpInsightsService,
    private val objectMapper: ObjectMapper
) {

    private val log = LoggerFactory.getLogger(javaClass)

    data class ToolOutcome(val text: String, val isError: Boolean = false)

    data class ToolMeta(val name: String, val description: String)

    private data class Tool(
        val name: String,
        val description: String,
        val inputSchema: Map<String, Any?>,
        val handler: (JsonNode?) -> Any?
    )

    private val tools: List<Tool> = listOf(

        // ==================== 元信息：先搞清楚数据与口径 ====================

        Tool(
            name = "get_data_coverage",
            description = "数据覆盖范围与截止日：各平台最早/最晚数据日期、罗盘首次上架表条数、本地在架款数。" +
                "凡涉及「最近 / 当前 / 今天」的问题，先调用本工具确认实际数据截止日，再推算日期区间。",
            inputSchema = schema()
        ) { mcpInsightsService.dataCoverage() },

        Tool(
            name = "list_warehouses",
            description = "仓库清单与前缀匹配规则。「主仓」是内置仓库组，按货号(msn)前缀最长匹配；" +
                "未匹配任何前缀归「未配置」。用户问某仓库（主仓/分仓/线下款）时先用本工具确认名称，再传给其他工具。",
            inputSchema = schema(
                props = mapOf(
                    "keyword" to prop("string", "仓库名关键词，模糊过滤")
                )
            )
        ) { args -> mcpInsightsService.warehouses(argText(args, "keyword")) },

        Tool(
            name = "list_categories",
            description = "类目清单。platform=vip 返回罗盘三级类目名称；platform=aikucun 返回爱库存一/二/三级类目与商品数。" +
                "用户用口语说「羽绒服」「裤子」时，先用本工具找到真实类目名，再把类目名传给品类分析/趋势工具。",
            inputSchema = schema(
                props = mapOf(
                    "platform" to prop("string", "平台：vip（唯品会罗盘，默认）/ aikucun（爱库存）", listOf("vip", "aikucun")),
                    "keyword" to prop("string", "类目关键词，模糊过滤")
                )
            )
        ) { args -> mcpInsightsService.categories(argText(args, "platform"), argText(args, "keyword")) },

        Tool(
            name = "explain_metrics",
            description = "指标口径说明：销售额、销量、曝光UV、点击率、转化率、动销率、拒退率、新品上架、主仓/分仓、爱库存取消与售后退款、时间口径。",
            inputSchema = schema(
                props = mapOf(
                    "topic" to prop("string", "指标或关键词，如：拒退率、主仓、新品、退款、客单价；空为全部")
                )
            )
        ) { args -> mcpInsightsService.explainMetrics(argText(args, "topic")) },

        // ==================== 唯品会（罗盘） ====================

        Tool(
            name = "sales_overview",
            description = "唯品会销售总览：区间销售额/销量/曝光UV/商详UV/客户数/转化率/动销率，含对比周期与按日趋势。" +
                "适用于「最近卖得怎么样」「环比如何」。仓库维度用 warehouses 传 list_warehouses 的名称。",
            inputSchema = schema(
                props = mapOf(
                    "days" to prop("integer", "最近 N 天（锚定罗盘最新数据日），与 startDate/endDate 二选一"),
                    "startDate" to prop("string", "开始日期 yyyy-MM-dd"),
                    "endDate" to prop("string", "结束日期 yyyy-MM-dd"),
                    "warehouses" to prop("string", "仓库，多个用英文逗号分隔；如：主仓。空为全部"),
                    "compare" to prop("string", "对比周期：prev（上一周期，默认）/ lastMonth / lastYear / both / none")
                )
            )
        ) { args ->
            compassAnalysisService.overview(
                days = argInt(args, "days"),
                startDate = argDate(args, "startDate"),
                endDate = argDate(args, "endDate"),
                warehouses = argList(args, "warehouses"),
                compare = argText(args, "compare")
            )
        },

        Tool(
            name = "sales_products",
            description = "唯品会单品销售分析（分页）：按款号 osn 或货号 msn 聚合销售、曝光、转化、拒退，可筛仓库/三级类目。" +
                "「卖得最好的款」「某款最近卖了多少」用本工具；款号=osn，货号=msn，不要混用。",
            inputSchema = schema(
                props = mapOf(
                    "days" to prop("integer", "最近 N 天，与 startDate/endDate 二选一"),
                    "startDate" to prop("string", "开始日期 yyyy-MM-dd"),
                    "endDate" to prop("string", "结束日期 yyyy-MM-dd"),
                    "warehouses" to prop("string", "仓库，多个用英文逗号分隔"),
                    "categories" to prop("string", "三级类目，多个用英文逗号分隔；先用 list_categories 取真实名称"),
                    "keyword" to prop("string", "款号/货号/商品名称关键字"),
                    "msns" to prop("string", "货号（msn），多个用英文逗号分隔（精确）"),
                    "osns" to prop("string", "款号（osn），多个用英文逗号分隔（精确）"),
                    "granularity" to prop("string", "聚合粒度：msn（货号，默认）/ osn（款号）", listOf("msn", "osn")),
                    "sortBy" to prop("string", "排序字段：salesAmount / salesQty / exposureUv / detailUv / conversionRate / rejectRate"),
                    "sortOrder" to prop("string", "排序方向：asc / desc", listOf("asc", "desc")),
                    "page" to prop("integer", "页码，从 1 开始，默认 1"),
                    "pageSize" to prop("integer", "每页条数，默认 20，最大 50")
                )
            )
        ) { args ->
            compassAnalysisService.products(
                days = argInt(args, "days"),
                startDate = argDate(args, "startDate"),
                endDate = argDate(args, "endDate"),
                warehouses = argList(args, "warehouses"),
                categories = argList(args, "categories"),
                keyword = argText(args, "keyword"),
                msns = argList(args, "msns"),
                osns = argList(args, "osns"),
                granularity = argText(args, "granularity"),
                sortBy = argText(args, "sortBy"),
                sortOrder = argText(args, "sortOrder"),
                pageNum = pageNum(args),
                pageSize = pageSize(args)
            )
        },

        Tool(
            name = "vip_category_analysis",
            description = "唯品会三级类目结构分析：各三级类目的销售额/销量占比与环比。" +
                "适用于「哪个品类卖得好」「品类占比」。只要单个品类的趋势请用 vip_category_trend。",
            inputSchema = schema(
                props = mapOf(
                    "days" to prop("integer", "最近 N 天，与 startDate/endDate 二选一"),
                    "startDate" to prop("string", "开始日期 yyyy-MM-dd"),
                    "endDate" to prop("string", "结束日期 yyyy-MM-dd"),
                    "warehouses" to prop("string", "仓库，多个用英文逗号分隔"),
                    "compare" to prop("string", "对比周期：prev（默认）/ lastMonth / lastYear / both / none")
                )
            )
        ) { args ->
            compassAnalysisService.categories(
                days = argInt(args, "days"),
                startDate = argDate(args, "startDate"),
                endDate = argDate(args, "endDate"),
                warehouses = argList(args, "warehouses"),
                compare = argText(args, "compare")
            )
        },

        Tool(
            name = "vip_category_trend",
            description = "唯品会单类目（或类目组）销售趋势：按仓库筛选，自动按日/周/月给出趋势、环比/同比与类目内 TOP 款。" +
                "「主仓羽绒服最近的销售变化」这类问题用它：category 传羽绒服（自动匹配三级类目），warehouses 传主仓。",
            inputSchema = schema(
                props = mapOf(
                    "category" to prop("string", "类目关键词或完整三级类目名，如：羽绒服、大衣、裤子"),
                    "categories" to prop("string", "多个完整三级类目名，英文逗号分隔（传入后忽略 category 的关键词匹配）"),
                    "warehouses" to prop("string", "仓库，多个用英文逗号分隔；如：主仓。未知名称会回退为主仓"),
                    "days" to prop("integer", "最近 N 天，默认 14，与 startDate/endDate 二选一"),
                    "startDate" to prop("string", "开始日期 yyyy-MM-dd"),
                    "endDate" to prop("string", "结束日期 yyyy-MM-dd"),
                    "compare" to prop("string", "对比：prev（上期）/ lastYear（去年同期）/ both（默认）/ none"),
                    "topLimit" to prop("integer", "返回类目内 TOP 款数量，默认 10，最大 50")
                )
            )
        ) { args ->
            mcpInsightsService.categoryTrend(
                category = argText(args, "category"),
                categories = argList(args, "categories"),
                warehouses = argList(args, "warehouses"),
                days = argInt(args, "days"),
                startDate = argDate(args, "startDate"),
                endDate = argDate(args, "endDate"),
                compare = argText(args, "compare"),
                topLimit = argInt(args, "topLimit")
            )
        },

        Tool(
            name = "vip_new_arrivals",
            description = "唯品会最近上架的新品：以罗盘导出的首次上架时间(compass_msn_shelf.first_shelf_time)为准，" +
                "按款号聚合，附首上架日期、图片、类目、仓库与上架后的销售表现。「最近上架了哪些新品」「这周上新了什么」用它。",
            inputSchema = schema(
                props = mapOf(
                    "days" to prop("integer", "最近 N 天有首次上架记录，默认 30，与 startDate/endDate 二选一"),
                    "startDate" to prop("string", "上架开始日期 yyyy-MM-dd"),
                    "endDate" to prop("string", "上架结束日期 yyyy-MM-dd"),
                    "warehouses" to prop("string", "仓库，多个用英文逗号分隔；如：主仓"),
                    "salesDays" to prop("integer", "上架后销售表现统计窗口天数，默认 30"),
                    "sortBy" to prop("string", "排序：firstShelf（上架时间，默认）/ salesAmount / salesQty"),
                    "limit" to prop("integer", "返回款数，默认 30，最大 200")
                )
            )
        ) { args ->
            mcpInsightsService.newArrivals(
                days = argInt(args, "days"),
                startDate = argDate(args, "startDate"),
                endDate = argDate(args, "endDate"),
                warehouses = argList(args, "warehouses"),
                salesDays = argInt(args, "salesDays"),
                sortBy = argText(args, "sortBy"),
                limit = argInt(args, "limit")
            )
        },

        Tool(
            name = "vip_new_products",
            description = "唯品会新品动销分析：区间内新出现的货号（或以某上新月份为批次）的动销率、销售额贡献与明细。" +
                "关注「新品卖得动吗 / 新品贡献」用它；只问「哪些新品」请用 vip_new_arrivals。",
            inputSchema = schema(
                props = mapOf(
                    "days" to prop("integer", "最近 N 天，与 startDate/endDate 二选一"),
                    "startDate" to prop("string", "开始日期 yyyy-MM-dd"),
                    "endDate" to prop("string", "结束日期 yyyy-MM-dd"),
                    "warehouses" to prop("string", "仓库，多个用英文逗号分隔"),
                    "compare" to prop("string", "对比周期：prev（默认）/ lastMonth / lastYear / both / none"),
                    "mode" to prop("string", "口径：range（区间动销，默认）/ launch（上新当月）/ next（上新次月）",
                        listOf("range", "launch", "next")),
                    "launchMonth" to prop("string", "上新月份 yyyy-MM，仅 launch/next 模式使用")
                )
            )
        ) { args ->
            compassAnalysisService.newProducts(
                days = argInt(args, "days"),
                startDate = argDate(args, "startDate"),
                endDate = argDate(args, "endDate"),
                warehouses = argList(args, "warehouses"),
                compare = argText(args, "compare"),
                mode = argText(args, "mode"),
                launchMonth = argText(args, "launchMonth")?.let { runCatching { java.time.YearMonth.parse(it.take(7)) }.getOrNull() }
            )
        },

        Tool(
            name = "vip_product_daily",
            description = "唯品会单款/单货号按日走势：指定款号 osn 或货号 msn，返回区间汇总与每日销量、销售额、曝光、转化。" +
                "「这个款最近每天卖多少 / 走势怎么样」用它。",
            inputSchema = schema(
                props = mapOf(
                    "osn" to prop("string", "款号（款维度查询，聚合该款全部货号）"),
                    "msn" to prop("string", "货号（单货号查询）；osn 与 msn 至少一个"),
                    "days" to prop("integer", "最近 N 天，与 startDate/endDate 二选一"),
                    "startDate" to prop("string", "开始日期 yyyy-MM-dd"),
                    "endDate" to prop("string", "结束日期 yyyy-MM-dd"),
                    "warehouses" to prop("string", "仓库，多个用英文逗号分隔")
                )
            )
        ) { args ->
            compassAnalysisService.productDaily(
                days = argInt(args, "days"),
                startDate = argDate(args, "startDate"),
                endDate = argDate(args, "endDate"),
                msn = argText(args, "msn"),
                osn = argText(args, "osn"),
                warehouses = argList(args, "warehouses")
            )
        },

        Tool(
            name = "vip_style_compare",
            description = "唯品会两个货号（msn）销售对比：同区间指标并排，以及各自峰值 14 天表现（可指定年份）。" +
                "「A 和 B 哪个卖得好」用它，必须正好 2 个货号。",
            inputSchema = schema(
                required = listOf("msns"),
                props = mapOf(
                    "msns" to prop("string", "两个货号（msn），英文逗号分隔"),
                    "year" to prop("integer", "峰值 14 天对比所选年份，默认今年"),
                    "warehouses" to prop("string", "仓库，多个用英文逗号分隔")
                )
            )
        ) { args ->
            compassAnalysisService.msnCompare(
                msns = argList(args, "msns").orEmpty(),
                year = argInt(args, "year"),
                years = null,
                warehouses = argList(args, "warehouses")
            )
        },

        Tool(
            name = "vip_warehouse_online",
            description = "各仓在线款数快照（单日）：按仓库统计在线货号、在线款号、动销货号与当月新品，含类目/价格段分布。" +
                "「主仓现在在架多少款 / 各仓在线款数」用它。货号明细默认只返回样本 50 条。",
            inputSchema = schema(
                props = mapOf(
                    "date" to prop("string", "快照日期 yyyy-MM-dd，默认罗盘最新数据日"),
                    "warehouses" to prop("string", "仓库，多个用英文逗号分隔；空为全部")
                )
            )
        ) { args ->
            val online = compassAnalysisService.warehouseOnline(
                date = argDate(args, "date"),
                warehouses = argList(args, "warehouses")
            )
            val ranked = online.byMsn.sortedWith(
                compareByDescending<CompassWarehouseOnlineMsnItem> { it.isActive }
                    .thenByDescending { it.salesQty }
            ).take(MAX_ONLINE_MSN_SAMPLE)
            linkedMapOf(
                "statDate" to online.statDate?.toString(),
                "warehouses" to online.warehouses,
                "summary" to online.summary,
                "byWarehouse" to online.byWarehouse,
                "byCategory" to online.byCategory.take(MAX_DIMENSION_ROWS),
                "byPriceBand" to online.byPriceBand,
                "totalMsnCount" to online.byMsn.size,
                "sampleMsns" to ranked
            )
        },

        Tool(
            name = "vip_warehouse_timeline",
            description = "各仓销售对比时间轴：按仓库给出区间汇总、同比变化与序列（去年同期可选返回）。" +
                "「各仓最近销售变化 / 主仓和其他仓对比」用它。区间超过 120 天时序列自动按月汇总，仍返回完整区间汇总。",
            inputSchema = schema(
                props = mapOf(
                    "days" to prop("integer", "最近 N 天，默认 14，与 startDate/endDate 二选一"),
                    "startDate" to prop("string", "开始日期 yyyy-MM-dd"),
                    "endDate" to prop("string", "结束日期 yyyy-MM-dd"),
                    "warehouses" to prop("string", "仓库，多个用英文逗号分隔；空为全部"),
                    "includeLastYear" to prop("boolean", "是否返回去年同期逐日序列，默认 false")
                )
            )
        ) { args ->
            val timeline = compassAnalysisService.warehouseTimeline(
                days = argInt(args, "days"),
                startDate = argDate(args, "startDate"),
                endDate = argDate(args, "endDate"),
                warehouses = argList(args, "warehouses")
            )
            val includeLastYear = argBool(args, "includeLastYear") ?: false
            val compress = timeline.days > SERIES_COMPRESS_DAYS
            linkedMapOf(
                "startDate" to timeline.startDate?.toString(),
                "endDate" to timeline.endDate?.toString(),
                "lastYearStartDate" to timeline.lastYearStartDate?.toString(),
                "lastYearEndDate" to timeline.lastYearEndDate?.toString(),
                "earliestDate" to timeline.earliestDate?.toString(),
                "days" to timeline.days,
                "trendGranularity" to if (compress) "month" else "day",
                "dates" to if (compress) emptyList<LocalDate>() else timeline.dates,
                "warehouses" to timeline.warehouses,
                "series" to timeline.series.map { series ->
                    linkedMapOf(
                        "warehouse" to series.warehouse,
                        "currentSummary" to series.currentSummary,
                        "lastYearSummary" to series.lastYearSummary,
                        "changes" to series.changes,
                        "current" to if (compress) monthlyWarehousePoints(series.current) else series.current,
                        "lastYear" to when {
                            !includeLastYear -> null
                            compress -> monthlyWarehousePoints(series.lastYear)
                            else -> series.lastYear
                        }
                    )
                }
            )
        },

        Tool(
            name = "vip_reject_analysis",
            description = "唯品会拒退分析：区间销售额、拒退数量/金额、拒退率、趋势（≤31 天按日、≤120 天按周、更长为按月）、" +
                "按仓库分布与拒退金额 TOP 货号（默认 20 条）。支持任意历史区间与跨年。",
            inputSchema = schema(
                props = mapOf(
                    "days" to prop("integer", "最近 N 天，与 startDate/endDate 二选一"),
                    "startDate" to prop("string", "开始日期 yyyy-MM-dd"),
                    "endDate" to prop("string", "结束日期 yyyy-MM-dd"),
                    "warehouses" to prop("string", "仓库，多个用英文逗号分隔；空为全部"),
                    "topLimit" to prop("integer", "拒退货号 TOP 数量，默认 20，最大 50")
                )
            )
        ) { args ->
            mcpInsightsService.rejectReport(
                days = argInt(args, "days"),
                startDate = argDate(args, "startDate"),
                endDate = argDate(args, "endDate"),
                warehouses = argList(args, "warehouses"),
                topLimit = argInt(args, "topLimit")
            )
        },

        Tool(
            name = "vip_monthly_report",
            description = "唯品会分仓 × 分月报表：任意日期区间（可跨年，如 2025-01-01~2026-11-30）按月和按仓库汇总销售额、销量、" +
                "拒退数量、拒退金额、拒退率与销售占比，并返回逐月逐仓明细行。适合「各仓分月的销售额和拒退金额」「2025 到 2026 每月卖了多少」。" +
                "仓库维度来自罗盘货号前缀配置；数据覆盖以 get_data_coverage 的 earliestDate~latestDate 为准。",
            inputSchema = schema(
                props = mapOf(
                    "startDate" to prop("string", "开始日期 yyyy-MM-dd，可早于任何近 N 天窗口；空则按 months 从最新数据日回溯"),
                    "endDate" to prop("string", "结束日期 yyyy-MM-dd，空为罗盘最新数据日"),
                    "months" to prop("integer", "未传 startDate 时回溯的月数，默认 12"),
                    "warehouses" to prop("string", "仓库，多个用英文逗号分隔；如：主仓,华南仓。空为全部（含未配置）"),
                    "categories" to prop("string", "三级类目，多个用英文逗号分隔；空为全部类目")
                )
            )
        ) { args ->
            mcpInsightsService.monthlyReport(
                startDate = argDate(args, "startDate"),
                endDate = argDate(args, "endDate"),
                months = argInt(args, "months"),
                warehouses = argList(args, "warehouses"),
                categories = argList(args, "categories")
            )
        },

        // ==================== 爱库存 ====================

        Tool(
            name = "aikucun_sales_overview",
            description = "爱库存销售总览：按下单时间统计订单数、买家数、商品件数、销售额、退款金额与按日趋势。" +
                "已按平台口径剔除取消订单（保全售后退款行）。默认最近 30 天。",
            inputSchema = schema(
                props = mapOf(
                    "startDate" to prop("string", "开始日期 yyyy-MM-dd，默认最近 30 天"),
                    "endDate" to prop("string", "结束日期 yyyy-MM-dd")
                )
            )
        ) { args ->
            aikucunSalesAnalyticsService.overview(
                argDate(args, "startDate"),
                argDate(args, "endDate")
            )
        },

        Tool(
            name = "aikucun_category_analysis",
            description = "爱库存类目/品牌销售分析：按类目（默认）或品牌维度的销售额、销量、占比。",
            inputSchema = schema(
                props = mapOf(
                    "startDate" to prop("string", "开始日期 yyyy-MM-dd，默认最近 30 天"),
                    "endDate" to prop("string", "结束日期 yyyy-MM-dd"),
                    "dimension" to prop("string", "维度：category（类目，默认）/ brand（品牌）", listOf("category", "brand"))
                )
            )
        ) { args ->
            aikucunSalesAnalyticsService.categories(
                argDate(args, "startDate"),
                argDate(args, "endDate"),
                argText(args, "dimension")
            )
        },

        Tool(
            name = "aikucun_region_analysis",
            description = "爱库存买家地域分析：按省份（默认）或城市维度的销售额、订单数与占比。",
            inputSchema = schema(
                props = mapOf(
                    "startDate" to prop("string", "开始日期 yyyy-MM-dd，默认最近 30 天"),
                    "endDate" to prop("string", "结束日期 yyyy-MM-dd"),
                    "dimension" to prop("string", "维度：province（省份，默认）/ city（城市）", listOf("province", "city"))
                )
            )
        ) { args ->
            aikucunSalesAnalyticsService.regions(
                argDate(args, "startDate"),
                argDate(args, "endDate"),
                argText(args, "dimension")
            )
        },

        Tool(
            name = "aikucun_activity_analysis",
            description = "爱库存活动效果分析：各个活动/频道的销售额、订单数与贡献占比。",
            inputSchema = schema(
                props = mapOf(
                    "startDate" to prop("string", "开始日期 yyyy-MM-dd，默认最近 30 天"),
                    "endDate" to prop("string", "结束日期 yyyy-MM-dd")
                )
            )
        ) { args ->
            aikucunSalesAnalyticsService.activities(
                argDate(args, "startDate"),
                argDate(args, "endDate")
            )
        },

        Tool(
            name = "aikucun_product_sales",
            description = "爱库存商品销售排行（分页）：按商品/款号统计销售额、销量、退款，可筛类目、款号与商品ID。",
            inputSchema = schema(
                props = mapOf(
                    "startDate" to prop("string", "开始日期 yyyy-MM-dd，默认最近 30 天"),
                    "endDate" to prop("string", "结束日期 yyyy-MM-dd"),
                    "keyword" to prop("string", "商品名称/款号/商品编码关键字"),
                    "categories" to prop("string", "类目，多个用英文逗号分隔"),
                    "styleNos" to prop("string", "款号，多个用英文逗号分隔"),
                    "itemCodes" to prop("string", "爱库存商品ID，多个用英文逗号分隔"),
                    "sortBy" to prop("string", "排序：salesAmount / salesQty / refundAmount"),
                    "page" to prop("integer", "页码，从 1 开始"),
                    "pageSize" to prop("integer", "每页条数，默认 20，最大 50")
                )
            )
        ) { args ->
            aikucunSalesAnalyticsService.products(
                startDate = argDate(args, "startDate"),
                endDate = argDate(args, "endDate"),
                pageNum = pageNum(args),
                pageSize = pageSize(args),
                keyword = argText(args, "keyword"),
                categories = argList(args, "categories"),
                styleNos = argList(args, "styleNos"),
                itemCodes = argList(args, "itemCodes"),
                sortBy = argText(args, "sortBy")
            )
        },

        Tool(
            name = "aikucun_order_status",
            description = "爱库存订单状态分布：待发货/已发货/已取消/售后退款/部分发货的单量与金额，" +
                "并给出取消金额(gross - net)。问「取消了多少 / 退款情况」用它。",
            inputSchema = schema(
                props = mapOf(
                    "startDate" to prop("string", "开始日期 yyyy-MM-dd，默认最近 30 天"),
                    "endDate" to prop("string", "结束日期 yyyy-MM-dd")
                )
            )
        ) { args ->
            mcpInsightsService.aikucunOrderStatus(
                argDate(args, "startDate"),
                argDate(args, "endDate")
            )
        },

        Tool(
            name = "aikucun_publish_status",
            description = "爱库存上传/审核状态：按款号 osn 或平台商品ID itemCode 查询 aikucun_product 与最近发布记录，" +
                "返回 uploaded、审核状态、驳回原因。「这个款上传爱库存了吗 / 审核通过没」用它。",
            inputSchema = schema(
                props = mapOf(
                    "osn" to prop("string", "款号"),
                    "itemCode" to prop("string", "爱库存平台商品ID")
                )
            )
        ) { args ->
            mcpInsightsService.aikucunPublishStatus(argText(args, "osn"), argText(args, "itemCode"))
        },

        Tool(
            name = "aikucun_orders",
            description = "爱库存订单列表（分页）：按订单号、状态、收货人/商品关键字与下单时间过滤。" +
                "手机号与地址只返回平台脱敏值，不含密文。",
            inputSchema = schema(
                props = mapOf(
                    "orderNo" to prop("string", "平台订单号 / 外部订单号（模糊）"),
                    "status" to prop("integer", "订单状态：1 待发货 / 2 已发货 / 3 已取消"),
                    "keyword" to prop("string", "收货人/手机号/地址（脱敏）/活动名称关键字"),
                    "startDate" to prop("string", "下单开始日期 yyyy-MM-dd"),
                    "endDate" to prop("string", "下单结束日期 yyyy-MM-dd"),
                    "page" to prop("integer", "页码，从 1 开始，默认 1"),
                    "pageSize" to prop("integer", "每页条数，默认 20，最大 50")
                )
            )
        ) { args ->
            val page = aikucunOrderService.page(
                pageNum = pageNum(args),
                pageSize = pageSize(args),
                orderNo = argText(args, "orderNo"),
                status = argInt(args, "status"),
                keyword = argText(args, "keyword"),
                startTime = argDateTime(args, "startDate", endOfDay = false),
                endTime = argDateTime(args, "endDate", endOfDay = true)
            )
            linkedMapOf(
                "pageNum" to page.current,
                "pageSize" to page.size,
                "total" to page.total,
                "records" to page.records.map { orderView(it) }
            )
        },

        Tool(
            name = "aikucun_order_detail",
            description = "爱库存单个订单详情：订单金额、状态、活动与商品明细行（含取消/售后状态）。" +
                "收货人、手机号、地址仅返回脱敏值。",
            inputSchema = schema(
                required = listOf("orderNo"),
                props = mapOf(
                    "orderNo" to prop("string", "爱库存平台订单号（精确）")
                )
            )
        ) { args ->
            val orderNo = argText(args, "orderNo") ?: throw IllegalArgumentException("请提供 orderNo")
            val detail = aikucunOrderService.detail(orderNo)
                ?: throw IllegalArgumentException("订单不存在：$orderNo")
            linkedMapOf(
                "order" to orderView(detail.order),
                "items" to detail.items.map { orderItemView(it) }
            )
        },

        // ==================== 跨平台 / 单款全景 ====================

        Tool(
            name = "style_360",
            description = "单款全景：一次返回本地商品与图片 SKU、罗盘首上架与近 N 天销售、仓库归属、" +
                "爱库存上传/审核/发布记录与库存断货预估。「这个款整体情况怎么样」用它。",
            inputSchema = schema(
                props = mapOf(
                    "osn" to prop("string", "款号"),
                    "msn" to prop("string", "货号（无款号时使用）"),
                    "days" to prop("integer", "销售统计最近 N 天，默认 14")
                )
            )
        ) { args ->
            mcpInsightsService.style360(
                osn = argText(args, "osn"),
                msn = argText(args, "msn"),
                days = argInt(args, "days")
            )
        },

        Tool(
            name = "platform_timeline",
            description = "跨平台销售对比时间轴：唯品会 / 天猫 / 拼多多 / 爱库存对比销量与销售额，支持任意历史区间。" +
                "「各平台最近卖得怎么样」用它；单一平台深挖请用对应平台工具。超过 120 天时序列自动按月汇总。",
            inputSchema = schema(
                props = mapOf(
                    "days" to prop("integer", "最近天数，默认取所选平台最近 14 个有数据的日期"),
                    "startDate" to prop("string", "开始日期 yyyy-MM-dd"),
                    "endDate" to prop("string", "结束日期 yyyy-MM-dd"),
                    "platforms" to prop("string", "平台，多个用英文逗号分隔：vip / tmall / pdd / aikucun"),
                    "shops" to prop("string", "店铺维度，多个用英文逗号分隔；空为全部")
                )
            )
        ) { args ->
            val timeline = platformTimelineService.timeline(
                days = argInt(args, "days"),
                startDate = argDate(args, "startDate"),
                endDate = argDate(args, "endDate"),
                platforms = argList(args, "platforms"),
                shops = argList(args, "shops")
            )
            val compress = timeline.days > SERIES_COMPRESS_DAYS
            linkedMapOf(
                "startDate" to timeline.startDate?.toString(),
                "endDate" to timeline.endDate?.toString(),
                "lastYearStartDate" to timeline.lastYearStartDate?.toString(),
                "lastYearEndDate" to timeline.lastYearEndDate?.toString(),
                "earliestDate" to timeline.earliestDate?.toString(),
                "days" to timeline.days,
                "trendGranularity" to if (compress) "month" else "day",
                "dates" to if (compress) emptyList<LocalDate>() else timeline.dates,
                "options" to timeline.options,
                "series" to timeline.series.map { series ->
                    linkedMapOf(
                        "key" to series.key,
                        "platform" to series.platform,
                        "shop" to series.shop,
                        "current" to if (compress) monthlyPlatformPoints(series.current) else series.current,
                        "lastYear" to if (compress) monthlyPlatformPoints(series.lastYear) else series.lastYear
                    )
                }
            )
        },

        // ==================== 商品 / 库存 ====================

        Tool(
            name = "search_products",
            description = "本地商品库搜索（款号 osn 维度）：商品信息、图片、款内货号、上架状态与近 7/30 天销量。",
            inputSchema = schema(
                props = mapOf(
                    "keyword" to prop("string", "商品名称模糊搜索"),
                    "osn" to prop("string", "款号，多个用英文逗号分隔（模糊匹配）"),
                    "msn" to prop("string", "货号，多个用英文逗号分隔"),
                    "category" to prop("string", "三级品类，多个用英文逗号分隔（精确匹配）"),
                    "status" to prop("integer", "SKU 聚合上架状态：0-全部下架，1-全部上架，2-部分上架"),
                    "page" to prop("integer", "页码，从 1 开始，默认 1"),
                    "pageSize" to prop("integer", "每页条数，默认 20，最大 50")
                )
            )
        ) { args ->
            val status = argInt(args, "status")?.takeIf { it in 0..2 }
            productService.page(
                pageNum = pageNum(args),
                pageSize = pageSize(args),
                name = argText(args, "keyword"),
                osn = argList(args, "osn"),
                msn = argList(args, "msn"),
                category = argList(args, "category"),
                status = status
            )
        },

        Tool(
            name = "get_product",
            description = "按款号 osn 或商品ID id 查看本地商品详情：商品字段、全部图片、SKU 与规格维度。",
            inputSchema = schema(
                props = mapOf(
                    "osn" to prop("string", "款号（唯一），优先使用"),
                    "id" to prop("integer", "商品ID")
                )
            )
        ) { args ->
            val osn = argText(args, "osn")
            val id = argLong(args, "id")
            val product = when {
                id != null -> productService.getById(id)
                osn != null -> productMapper.selectOne(QueryWrapper<ProductEntity>().eq("osn", osn))
                else -> throw IllegalArgumentException("osn 和 id 至少填写一个")
            } ?: throw IllegalArgumentException("商品不存在")
            productService.getDetail(product.id ?: throw IllegalArgumentException("商品不存在"))
                ?: throw IllegalArgumentException("商品不存在")
        },

        Tool(
            name = "query_inventory",
            description = "库存查询（分页）。source=box 查箱及仓位库存（本地仓），source=cloud 查云仓可售库存。",
            inputSchema = schema(
                props = mapOf(
                    "source" to prop("string", "库存来源：box（箱及仓位，默认）/ cloud（云仓）", listOf("box", "cloud")),
                    "keyword" to prop("string", "商品编码/条码/款号/商品名称/箱号等关键字"),
                    "warehouse" to prop("string", "仓库名称（box）"),
                    "stockType" to prop("string", "库存类型（box）"),
                    "location" to prop("string", "仓位（box，模糊匹配）"),
                    "brandName" to prop("string", "品牌名称（cloud，模糊匹配）"),
                    "branchName" to prop("string", "云仓分仓名称（cloud，模糊匹配）"),
                    "onlyInStock" to prop("boolean", "仅看有货（cloud），默认 false"),
                    "page" to prop("integer", "页码，从 1 开始，默认 1"),
                    "pageSize" to prop("integer", "每页条数，默认 20，最大 50")
                )
            )
        ) { args ->
            when (argText(args, "source")?.lowercase() ?: "box") {
                "cloud" -> cloudStockQueryService.page(
                    pageNum = pageNum(args),
                    pageSize = pageSize(args),
                    keyword = argText(args, "keyword"),
                    brandName = argText(args, "brandName"),
                    branchName = argText(args, "branchName"),
                    onlyInStock = argBool(args, "onlyInStock")
                )
                else -> boxStockQueryService.page(
                    pageNum = pageNum(args),
                    pageSize = pageSize(args),
                    keyword = argText(args, "keyword"),
                    stockType = argText(args, "stockType"),
                    location = argText(args, "location"),
                    warehouseName = argText(args, "warehouse")
                )
            }
        },

        Tool(
            name = "stockout_forecast",
            description = "断货预估（分页）：结合近期销量窗口与箱/云仓库存，返回预计断货天数、预警状态与建议。" +
                "「哪些款快断货了」用它。",
            inputSchema = schema(
                props = mapOf(
                    "windowDays" to prop("integer", "销量统计窗口天数，默认 7"),
                    "keyword" to prop("string", "款号/货号/商品名称关键字"),
                    "category" to prop("string", "三级品类"),
                    "status" to prop("string", "预警状态过滤"),
                    "sortBy" to prop("string", "排序字段"),
                    "sortOrder" to prop("string", "排序方向：asc / desc"),
                    "page" to prop("integer", "页码，从 1 开始，默认 1"),
                    "pageSize" to prop("integer", "每页条数，默认 20，最大 50")
                )
            )
        ) { args ->
            stockoutForecastService.page(
                pageNum = pageNum(args),
                pageSize = pageSize(args),
                windowDays = argInt(args, "windowDays") ?: 7,
                keyword = argText(args, "keyword"),
                osn = null,
                msn = null,
                category = argText(args, "category"),
                status = argText(args, "status"),
                sortBy = argText(args, "sortBy"),
                sortOrder = argText(args, "sortOrder"),
                warehouse = argText(args, "warehouse")
            )
        }
    )

    private val toolMap: Map<String, Tool> = tools.associateBy { it.name }

    fun descriptors(): List<Map<String, Any?>> = tools.map {
        mapOf(
            "name" to it.name,
            "description" to it.description,
            "inputSchema" to it.inputSchema
        )
    }

    fun listMeta(): List<ToolMeta> = tools.map { ToolMeta(it.name, it.description) }

    fun callTool(name: String, args: JsonNode?): ToolOutcome {
        val tool = toolMap[name] ?: return ToolOutcome("未知工具：$name", isError = true)
        return try {
            ToolOutcome(toJson(tool.handler(args)))
        } catch (e: Exception) {
            log.warn("MCP 工具执行失败: {}", name, e)
            ToolOutcome(e.message ?: "工具执行失败", isError = true)
        }
    }

    // ====================== 脱敏视图 ======================

    private fun orderView(order: AikucunOrderEntity): Map<String, Any?> = linkedMapOf(
        "orderNo" to order.orderNo,
        "outOrderNo" to order.outOrderNo,
        "orderSource" to order.orderSource,
        "orderChannel" to order.orderChannel,
        "status" to order.status,
        "statusLabel" to orderStatusLabel(order.status),
        "num" to order.num,
        "completed" to order.completed,
        "distributionOrder" to order.distributionOrder,
        "activityName" to order.activityName,
        "realPayAmount" to order.realPayAmount,
        "settlementPrice" to order.settlementPrice,
        "settlementPriceAftProm" to order.settlementPriceAftProm,
        "freightPrice" to order.freightPrice,
        "orderCreateTime" to order.orderCreateTime?.toString(),
        "paymentTime" to order.paymentTime?.toString(),
        "completeTime" to order.completeTime?.toString(),
        "receiverProvince" to order.receiverProvince,
        "receiverCity" to order.receiverCity,
        "receiverDistrict" to order.receiverDistrict,
        "receiverName" to order.receiverNameMask,
        "receiverMobile" to order.receiverMobileMask,
        "receiverAddress" to order.receiverDetailAddressMask,
        "encryptFlag" to order.encryptFlag,
        "merchantRemark" to order.merchantRemark,
        "requireMemo" to order.requireMemo,
        "itemCount" to order.itemCount,
        "goodsSummary" to order.goodsSummary
    )

    private fun orderItemView(item: AikucunOrderItemEntity): Map<String, Any?> = linkedMapOf(
        "skuOrderNo" to item.skuOrderNo,
        "skuOrderStatus" to item.skuOrderStatus,
        "skuOrderStatusLabel" to skuStatusLabel(item.skuOrderStatus),
        "cancelReason" to item.cancelReason,
        "goodsName" to item.goodsName,
        "barcode" to item.barcode,
        "merchantSkuCode" to item.merchantSkuCode,
        "modelNo" to item.modelNo,
        "merStyleNo" to item.merStyleNo,
        "itemCode" to item.itemCode,
        "goodsSpec" to item.goodsSpec,
        "brandName" to item.brandName,
        "realPayAmount" to item.realPayAmount,
        "refundAmount" to item.refundAmount,
        "skuNum" to item.skuNum,
        "sentNum" to item.sentNum,
        "cancelNum" to item.cancelNum,
        "onAfterSaleNum" to item.onAfterSaleNum,
        "goodsImage" to item.goodsImage,
        "productTags" to item.productTags
    )

    private fun orderStatusLabel(status: Int): String = when (status) {
        1 -> "待发货"
        2 -> "已发货"
        3 -> "已取消"
        else -> "其他($status)"
    }

    private fun skuStatusLabel(status: Int?): String? = when (status) {
        1 -> "待发货"
        2 -> "已发货"
        6 -> "用户取消/售后退款"
        7 -> "系统取消"
        21 -> "部分发货"
        else -> status?.let { "其他($it)" }
    }

    // ====================== 参数解析 ======================

    private fun schema(
        required: List<String> = emptyList(),
        props: Map<String, Any?> = emptyMap()
    ): Map<String, Any?> = buildMap {
        put("type", "object")
        put("properties", props)
        if (required.isNotEmpty()) put("required", required)
    }

    private fun prop(type: String, description: String, enum: List<String>? = null): Map<String, Any?> =
        buildMap {
            put("type", type)
            put("description", description)
            if (enum != null) put("enum", enum)
        }

    private fun argText(args: JsonNode?, name: String): String? =
        args?.get(name)?.takeIf { !it.isNull }?.asText()?.trim()?.takeIf { it.isNotEmpty() }

    private fun argInt(args: JsonNode?, name: String): Int? =
        argText(args, name)?.toIntOrNull()

    private fun argLong(args: JsonNode?, name: String): Long? =
        argText(args, name)?.toLongOrNull()

    private fun argBool(args: JsonNode?, name: String): Boolean? {
        val value = argText(args, name)?.lowercase() ?: return null
        return when (value) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            else -> null
        }
    }

    private fun argList(args: JsonNode?, name: String): List<String>? {
        val node = args?.get(name)?.takeIf { !it.isNull } ?: return null
        val values = if (node.isArray) {
            node.mapNotNull { it.asText()?.trim()?.takeIf(String::isNotEmpty) }
        } else {
            node.asText().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        }
        return values.takeIf { it.isNotEmpty() }
    }

    private fun argDate(args: JsonNode?, name: String): LocalDate? =
        argText(args, name)?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }

    private fun argDateTime(args: JsonNode?, name: String, endOfDay: Boolean): LocalDateTime? {
        val text = argText(args, name) ?: return null
        runCatching { LocalDateTime.parse(text.replace(' ', 'T')) }.getOrNull()?.let { return it }
        val date = runCatching { LocalDate.parse(text.take(10)) }.getOrNull() ?: return null
        return if (endOfDay) date.atTime(23, 59, 59) else date.atStartOfDay()
    }

    private fun pageNum(args: JsonNode?): Long = (argLong(args, "page") ?: 1L).coerceAtLeast(1)

    private fun pageSize(args: JsonNode?): Long = (argLong(args, "pageSize") ?: 20L).coerceIn(1, MAX_PAGE_SIZE)

    /** 长区间把逐日序列按月折叠，避免 MCP 响应过大 */
    private fun monthlyWarehousePoints(points: List<CompassWarehouseTimelinePoint>): List<Map<String, Any?>> {
        val buckets = LinkedHashMap<String, MutableList<CompassWarehouseTimelinePoint>>()
        points.forEach { point ->
            buckets.getOrPut(YearMonth.from(point.statDate).toString()) { mutableListOf() }.add(point)
        }
        return buckets.map { (month, list) ->
            val qty = list.sumOf { it.salesQty }
            val amount = list.fold(BigDecimal.ZERO) { acc, p -> acc.add(p.salesAmount) }
            val exposure = list.sumOf { it.exposureUv }
            val detail = list.sumOf { it.detailUv }
            val customer = list.sumOf { it.customerCount }
            val rejectQty = list.sumOf { it.rejectQty }
            linkedMapOf(
                "month" to month,
                "salesQty" to qty,
                "salesAmount" to amount,
                "rejectQty" to rejectQty,
                "exposureUv" to exposure,
                "detailUv" to detail,
                "customerCount" to customer,
                "rejectRate" to percent(rejectQty, qty),
                "clickRate" to percent(detail, exposure),
                "conversionRate" to percent(customer, detail)
            )
        }
    }

    private fun monthlyPlatformPoints(points: List<PlatformTimelinePoint>): List<Map<String, Any?>> {
        val buckets = LinkedHashMap<String, MutableList<PlatformTimelinePoint>>()
        points.forEach { point ->
            val date = point.statDate ?: return@forEach
            buckets.getOrPut(YearMonth.from(date).toString()) { mutableListOf() }.add(point)
        }
        return buckets.map { (month, list) ->
            val qty = list.sumOf { it.salesQty }
            val amount = list.fold(BigDecimal.ZERO) { acc, p -> acc.add(p.salesAmount) }
            val exposure = list.sumOf { it.exposureUv }
            val detail = list.sumOf { it.detailUv }
            val customer = list.sumOf { it.customerCount }
            linkedMapOf(
                "month" to month,
                "salesQty" to qty,
                "salesAmount" to amount,
                "exposureUv" to exposure,
                "detailUv" to detail,
                "customerCount" to customer,
                "conversionRate" to percent(customer, detail)
            )
        }
    }

    private fun percent(numerator: Long, denominator: Long): BigDecimal =
        if (denominator <= 0L) BigDecimal.ZERO
        else BigDecimal.valueOf(numerator).multiply(BigDecimal.valueOf(100))
            .divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP)

    private fun toJson(value: Any?): String =
        runCatching { objectMapper.writeValueAsString(value) }.getOrDefault("null")

    companion object {
        private const val MAX_PAGE_SIZE = 50L
        private const val MAX_ONLINE_MSN_SAMPLE = 50
        private const val MAX_DIMENSION_ROWS = 100
        private const val SERIES_COMPRESS_DAYS = 120
    }
}
