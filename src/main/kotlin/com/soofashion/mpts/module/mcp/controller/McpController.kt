package com.soofashion.mpts.module.mcp.controller

import com.soofashion.mpts.module.mcp.service.McpTokenService
import com.soofashion.mpts.module.mcp.service.McpToolService
import jakarta.servlet.http.HttpServletRequest
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper

/**
 * MCP Streamable HTTP 端点（JSON-RPC 2.0）
 *
 * 鉴权：每个请求都必须携带访问令牌，支持三种请求头：
 * Authorization: Bearer <token>、X-MCP-Key、X-Api-Key（WorkBuddy 连接器可任选其一映射）。
 * 令牌在后台 MCP 设置中创建，长期有效、可随时删除；服务端无状态，不使用 Mcp-Session-Id。
 *
 * 该路径不走站点 JWT / 来源 / 签名拦截器，由本控制器自行鉴权。
 */
@RestController
@RequestMapping("/api/mcp")
class McpController(
    private val tokenService: McpTokenService,
    private val toolService: McpToolService,
    private val objectMapper: ObjectMapper,
    @Value($$"${app.version:0.0.8}") private val appVersion: String
) {

    private val log = LoggerFactory.getLogger(javaClass)

    @PostMapping
    fun post(request: HttpServletRequest): ResponseEntity<String> {
        val principal = tokenService.authenticate(
            listOf(
                request.getHeader(McpTokenService.AUTH_HEADER),
                request.getHeader(McpTokenService.MCP_KEY_HEADER),
                request.getHeader(McpTokenService.API_KEY_HEADER)
            )
        ) ?: return unauthorized()

        val body = try {
            request.inputStream.readBytes().toString(Charsets.UTF_8)
        } catch (e: Exception) {
            return rpcError(null, -32700, "读取请求体失败")
        }
        if (body.isBlank()) return rpcError(null, -32700, "请求体不能为空")

        val root = try {
            objectMapper.readTree(body)
        } catch (e: Exception) {
            return rpcError(null, -32700, "JSON 解析失败")
        }
        if (root.isArray) return rpcError(null, -32600, "不支持批量请求")

        val method = root.get("method")?.takeIf { !it.isNull }?.asText()
            ?: return rpcError(root.get("id"), -32600, "缺少 method")
        val id = root.get("id")?.takeIf { !it.isNull }
        val params = root.get("params")

        // JSON-RPC 通知不需要响应
        if (id == null) return ResponseEntity.accepted().build()

        return when (method) {
            "initialize" -> handleInitialize(id, params, principal)
            "ping" -> jsonResponse(rpcResult(id, emptyMap<String, Any>()))
            "tools/list" -> jsonResponse(rpcResult(id, mapOf("tools" to toolService.descriptors())))
            "tools/call" -> {
                val name = params?.get("name")?.takeIf { !it.isNull }?.asText()
                    ?: return rpcError(id, -32602, "缺少工具名称")
                val outcome = toolService.callTool(name, params.get("arguments"))
                jsonResponse(
                    rpcResult(
                        id,
                        mapOf(
                            "content" to listOf(mapOf("type" to "text", "text" to outcome.text)),
                            "isError" to outcome.isError
                        )
                    )
                )
            }
            else -> rpcError(id, -32601, "不支持的方法：$method")
        }
    }

    /** Streamable HTTP 允许服务端拒绝 SSE 长连接，客户端会回退到普通 POST */
    @GetMapping
    fun get(): ResponseEntity<Void> =
        ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
            .header(HttpHeaders.ALLOW, "POST, DELETE")
            .build()

    /** 无状态服务，关闭会话只需停止请求；保留该方法以兼容 MCP 客户端的会话清理 */
    @DeleteMapping
    fun delete(): ResponseEntity<Void> = ResponseEntity.noContent().build()

    private fun handleInitialize(
        id: JsonNode?,
        params: JsonNode?,
        principal: McpTokenService.TokenPrincipal
    ): ResponseEntity<String> {
        val requested = params?.get("protocolVersion")?.takeIf { !it.isNull }?.asText()
        val protocolVersion = if (requested in SUPPORTED_PROTOCOLS) requested!! else LATEST_PROTOCOL
        val result = mapOf(
            "protocolVersion" to protocolVersion,
            "capabilities" to mapOf("tools" to mapOf("listChanged" to false)),
            "serverInfo" to mapOf("name" to "mpts", "version" to appVersion),
            "instructions" to INSTRUCTIONS
        )
        log.info("MCP initialize: token={}, client={}", principal.name, params?.get("clientInfo")?.toString())
        return jsonResponse(rpcResult(id, result))
    }

    private fun rpcResult(id: JsonNode?, result: Any?): String =
        objectMapper.writeValueAsString(mapOf("jsonrpc" to "2.0", "id" to id, "result" to result))

    private fun rpcError(id: JsonNode?, code: Int, message: String): ResponseEntity<String> =
        jsonResponse(
            objectMapper.writeValueAsString(
                mapOf(
                    "jsonrpc" to "2.0",
                    "id" to id,
                    "error" to mapOf("code" to code, "message" to message)
                )
            )
        )

    private fun unauthorized(): ResponseEntity<String> =
        ResponseEntity.status(HttpStatus.UNAUTHORIZED)
            .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer realm=\"mpts\"")
            .contentType(MediaType.APPLICATION_JSON)
            .body(
                objectMapper.writeValueAsString(
                    mapOf(
                        "jsonrpc" to "2.0",
                        "id" to null,
                        "error" to mapOf(
                            "code" to -32001,
                            "message" to "缺少或无效的访问令牌：请携带 Authorization: Bearer <token>，" +
                                "或 X-MCP-Key / X-Api-Key 请求头"
                        )
                    )
                )
            )

    private fun jsonResponse(body: String): ResponseEntity<String> =
        ResponseEntity.ok()
            .contentType(MediaType.APPLICATION_JSON)
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .body(body)

    companion object {
        private const val LATEST_PROTOCOL = "2025-06-18"
        private val SUPPORTED_PROTOCOLS = setOf("2024-11-05", "2025-03-26", "2025-06-18")

        /** 工具路由指南：直接注入模型上下文，决定它会怎么用这些工具 */
        private val INSTRUCTIONS = """
            MPTS 服装业务 MCP 服务：唯品会（罗盘）+ 爱库存数据分析。请求头需携带访问令牌
            （Authorization: Bearer <token> / X-MCP-Key / X-Api-Key 任一）。
            令牌在网站后台「系统配置 → 网站设置 → MCP 接口」创建。

            【基本口径】
            - osn = 款号（款），msn = 货号（色/码组合到货号），不要混用。
            - 金额单位一律为元；百分比字段已乘 100。
            - 唯品会按下单统计日 stat_date；爱库存按下单时间 order_create_time（左闭右开）。
            - 罗盘数据每日导入，当天可能还没数据。

            【时间范围：不设上限】
            - 所有工具都接受任意 startDate/endDate，可覆盖 get_data_coverage 返回的 earliestDate~latestDate 全区间，
              可跨月、跨年（例如 2025-01-01~2026-11-30），也可以直接给整年。
            - 「最近 / 现在 / 今天」才需要锚定 latestDate；给出明确日期或年份时按用户区间全量查询，不要缩短。
            - 工具已挂载在本次会话中；数据类问题必须先调用工具取数，不得以「没有查询通道」「只有近 15 天快照」
              「字段未入库」为由拒绝或让用户自己导出。

            【提问前的三步定位】
            1. 只要问题含「最近 / 现在 / 今天 / 本周」，先调 get_data_coverage 取各平台 latestDate，
               以它作为「最近」的锚点，再换算日期区间。
            2. 出现仓库名（主仓 / 分仓 / 某仓 / 线下款）先调 list_warehouses 确认名称；
               主仓是内置仓库组，按货号前缀最长匹配，未匹配归「未配置」。
            3. 出现口语化品类（羽绒服、裤子、大衣…）先用 list_categories(platform=vip 或 aikucun)
               找到真实三级类目；vip_category_trend 也支持直接传关键词自动匹配。

            【常见问题 → 工具】
            - 「最近上架了哪些新品」→ vip_new_arrivals（罗盘首次上架时间 compass_msn_shelf）。
            - 「新品卖得动吗 / 新品贡献」→ vip_new_products。
            - 「主仓羽绒服最近的销售变化」→ vip_category_trend(category=羽绒服, warehouses=主仓)；
              同时给出 current / prevPeriod / lastYearPeriod / trend / topProducts。
            - 「最近卖得怎么样 / 环比」→ sales_overview；跨平台对比 → platform_timeline。
            - 「哪个品类卖得好 / 品类占比」→ vip_category_analysis（唯品会）/ aikucun_category_analysis。
            - 「卖得最好的款 / 某款卖多少」→ sales_products（granularity=osn 或 msn）。
            - 「某款每天走势」→ vip_product_daily；「A 和 B 哪个卖得好」→ vip_style_compare（正好 2 个货号）。
            - 「某仓在架多少款 / 各仓在线款数」→ vip_warehouse_online。
            - 「各仓最近销售变化 / 分仓对比」→ vip_warehouse_timeline。
            - 「退款 / 拒退高不高」→ vip_reject_analysis（唯品会拒退）；爱库存用 aikucun_order_status。
              罗盘已入库 reject_qty / reject_amount，任意区间都能查，不要说不存在该口径。
            - 「各仓分月的销售额和拒退金额 / 2025-2026 每月各仓卖了多少」→ vip_monthly_report
              （startDate/endDate 传完整区间，返回 byMonth、byWarehouse、rows 逐月逐仓明细）。
            - 「这个款整体情况」→ style_360（商品、图片 SKU、罗盘销售、仓库、爱库存上传、库存）。
            - 爱库存：销售 aikucun_sales_overview；类目/品牌 aikucun_category_analysis；
              地域 aikucun_region_analysis；活动 aikucun_activity_analysis；商品排行 aikucun_product_sales；
              订单 aikucun_orders / aikucun_order_detail；取消与退款 aikucun_order_status；
              上传审核 aikucun_publish_status。
            - 库存：query_inventory（box 本地箱仓 / cloud 云仓）；断货风险 stockout_forecast。

            【爱库存状态口径】
            - 取消：订单 status=3，或商品行 sku_order_status 6/7 且取消原因不含「退」，不计销售额。
            - 售后退款：取消原因含「退」，销售额照常计入，退款金额单独统计。
            - 订单状态：1 待发货、2 已发货、3 已取消、6 售后退款、21 部分发货。

            【回答要求】
            - 先查数再下结论；按用户问题直接给出结果与关键数字，不要罗列操作步骤。
            - 可以给简表/要点，但不要展示工具名、调用参数或原始 JSON。
            - 数据缺失或区间无记录时，直接说明实际数据截止日与建议区间。
            - 涉及他人隐私的收货人、手机号、地址只输出脱敏值，不要尝试还原。
        """.trimIndent()
    }
}
