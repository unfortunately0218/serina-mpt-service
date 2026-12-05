package com.soofashion.mpts.module.ecommerce.entity

import java.math.BigDecimal

/**
 * Excel 表头 → 实体字段赋值器（导入时按表头名映射，缺失列保持空值）。
 */
object PddMetricMapping {
    val setters: Map<String, (PddDailySalesEntity, BigDecimal?) -> Unit> = mapOf(
        "净访客" to { e, v -> e.netVisitors = v?.toInt() },
        "销售额" to { e, v -> e.salesAmount = v },
        "成交订单数" to { e, v -> e.orderCount = v?.toInt() },
        "成交买家数" to { e, v -> e.buyerCount = v?.toInt() },
        "访客" to { e, v -> e.visitors = v?.toInt() },
        "收藏数" to { e, v -> e.favoriteCount = v?.toInt() },
        "收藏率" to { e, v -> e.favoriteRate = v },
        "UV" to { e, v -> e.uvValue = v },
        "补单金额" to { e, v -> e.supplementAmount = v },
        "退款金额" to { e, v -> e.refundAmount = v },
        "客单价" to { e, v -> e.avgOrderValue = v },
        "总花费" to { e, v -> e.totalCost = v },
        "总成交" to { e, v -> e.totalDeal = v },
        "成交占比" to { e, v -> e.dealRatio = v },
        "产出比" to { e, v -> e.outputRatio = v },
        "支付转化率" to { e, v -> e.payConversionRate = v },
        "成交转化率" to { e, v -> e.dealConversionRate = v },
        "实收" to { e, v -> e.netIncome = v },
        "退款率" to { e, v -> e.refundRate = v },
        "退款单数" to { e, v -> e.refundOrders = v?.toInt() },
        "粗算实发单数" to { e, v -> e.roughShipOrders = v?.toInt() },
        "补单数量" to { e, v -> e.supplementQty = v?.toInt() },
        "销售件数" to { e, v -> e.salesQty = v?.toInt() },
        "转化率" to { e, v -> e.conversionRate = v },
    )

    /** 源文件为小数比率，入库统一换算为百分比 */
    val percentHeaders: Set<String> = setOf("收藏率", "成交占比", "支付转化率", "成交转化率", "退款率", "转化率")

}
