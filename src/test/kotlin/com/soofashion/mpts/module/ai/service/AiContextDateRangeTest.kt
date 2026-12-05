package com.soofashion.mpts.module.ai.service

import com.soofashion.mpts.module.inventory.service.StockoutForecastService
import com.soofashion.mpts.module.product.dao.ProductMapper
import com.soofashion.mpts.module.system.service.SysConfigService
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class AiContextDateRangeTest {

    private val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val today = LocalDate.now()

    private fun newService(): AiContextService {
        val sysConfig = Mockito.mock(SysConfigService::class.java)
        Mockito.`when`(sysConfig.getValue(Mockito.anyString(), Mockito.anyString())).thenReturn("")
        val jdbc = Mockito.mock(JdbcTemplate::class.java) { inv ->
            val sql = inv.arguments.firstOrNull() as? String ?: ""
            val osn = inv.arguments.getOrNull(1) as? String
            when {
                inv.method.name == "queryForMap" -> {
                    if (sql.contains("max_date")) {
                        mapOf(
                            "min_date" to LocalDate.of(2024, 1, 1),
                            "max_date" to LocalDate.of(2026, 10, 27)
                        )
                    } else {
                        emptyMap<String, Any>()
                    }
                }
                sql.contains("YEAR(stat_date)") -> yearlyRows(osn)
                sql.contains("first_date") -> listOf(
                    mapOf(
                        "first_date" to LocalDate.of(2024, 3, 1),
                        "last_date" to LocalDate.of(2026, 10, 20),
                        "product_name" to "测试款",
                        "msn" to "X5407026",
                        "brand_name" to "测试品牌",
                        "category_name" to "大衣"
                    )
                )
                else -> Mockito.RETURNS_DEFAULTS.answer(inv)
            }
        }
        return AiContextService(
            sysConfig,
            Mockito.mock(ProductMapper::class.java),
            jdbc,
            Mockito.mock(StockoutForecastService::class.java)
        )
    }

    private fun yearlyRows(osn: String?): List<Map<String, Any>> =
        when (osn) {
            "X5407026698" -> listOf(
                mapOf(
                    "y" to 2026, "qty" to 120L, "amount" to BigDecimal("6000"), "exposure" to 1000L,
                    "detail_uv" to 200L, "days" to 50, "peak_qty" to 5L
                )
            )
            "X5407026514" -> listOf(
                mapOf(
                    "y" to 2025, "qty" to 300L, "amount" to BigDecimal("15000"), "exposure" to 3000L,
                    "detail_uv" to 600L, "days" to 120, "peak_qty" to 8L
                )
            )
            else -> emptyList()
        }

    @Test
    fun `resolves this year and last year for cross-year comparison`() {
        val prompt = newService().buildSystemPrompt(
            "对比X5407026698今年的销售数据，与他的前身X5407026514去年的销售数据"
        )
        assertTrue(prompt.contains("罗盘销售数据覆盖：2024-01-01 ~ 2026-10-27"))
        assertTrue(prompt.contains("今年（${today.year}-01-01 ~ ${today.format(dateFmt)}）"))
        assertTrue(prompt.contains("去年（${today.year - 1} 年）"))
        assertTrue(prompt.contains("2026 年（截至最新数据）：销量 120 件"))
        assertTrue(prompt.contains("2025 年（全年）：销量 300 件"))
    }

    @Test
    fun `defaults to full history instead of last 15 days`() {
        val prompt = newService().buildSystemPrompt("X5407026698 的销售数据")
        assertTrue(prompt.contains("全部历史数据（2024-01-01 ~ 2026-10-27）"))
    }

    @Test
    fun `resolves multiple year month ranges`() {
        val prompt = newService().buildSystemPrompt("对比2025年1-6月和2024年1-6月的销售数据")
        assertTrue(prompt.contains("2025年1-6月"))
        assertTrue(prompt.contains("2024年1-6月"))
    }

    @Test
    fun `resolves explicit date range and last month`() {
        val explicit = newService().buildSystemPrompt("查一下2024年1月1日到2024年12月31日的销售")
        assertTrue(explicit.contains("2024-01-01 ~ 2024-12-31"))

        val lastMonthEnd = today.withDayOfMonth(1).minusDays(1)
        val lastMonthStart = lastMonthEnd.withDayOfMonth(1)
        val prompt = newService().buildSystemPrompt("上个月的销售数据")
        assertTrue(prompt.contains("上月（${lastMonthStart.format(dateFmt)} ~ ${lastMonthEnd.format(dateFmt)}）"))
    }

    @Test
    fun `resolves same period last year`() {
        val start = LocalDate.of(today.year - 1, 1, 1)
        val end = today.minusYears(1)
        val prompt = newService().buildSystemPrompt("去年同期卖了多少钱")
        assertTrue(prompt.contains("去年同期（${start.format(dateFmt)} ~ ${end.format(dateFmt)}）"))
    }
}
