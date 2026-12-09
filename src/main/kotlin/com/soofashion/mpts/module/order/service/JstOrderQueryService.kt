package com.soofashion.mpts.module.order.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.order.dao.JstOrderMapper
import com.soofashion.mpts.module.order.dto.JstOrderFilter
import com.soofashion.mpts.module.order.dto.JstOrderPageVO
import com.soofashion.mpts.module.order.dto.JstOrderQueryRequest
import com.soofashion.mpts.module.order.dto.JstOrderRowVO
import com.soofashion.mpts.module.order.entity.JstOrderEntity
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * 聚水潭订单查询。
 *
 * 29 个维度全部支持筛选；字段名走白名单映射到物理列，避免拼接 SQL 注入。
 */
@Service
class JstOrderQueryService(
    private val jstOrderMapper: JstOrderMapper,
    private val jdbcTemplate: JdbcTemplate
) {

    private val dateTimeFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    fun page(request: JstOrderQueryRequest): JstOrderPageVO {
        val pageNum = request.page.coerceAtLeast(1)
        val pageSize = request.pageSize.coerceIn(1, 200)
        val wrapper = QueryWrapper<JstOrderEntity>()

        request.filters.forEach { filter -> applyFilter(wrapper, filter) }

        val sortColumn = request.sortField
            ?.takeIf { it.isNotBlank() }
            ?.let { field ->
                COLUMNS[field] ?: throw IllegalArgumentException("不支持的排序字段：$field")
            }
        if (sortColumn != null) {
            if (request.sortOrder.equals("asc", ignoreCase = true)) {
                wrapper.orderByAsc(sortColumn)
            } else {
                wrapper.orderByDesc(sortColumn)
            }
        } else {
            wrapper.orderByDesc("order_time").orderByDesc("id")
        }

        val result = jstOrderMapper.selectPage(Page<JstOrderEntity>(pageNum.toLong(), pageSize.toLong()), wrapper)
        return JstOrderPageVO(
            records = result.records.map { it.toRow() },
            total = result.total,
            page = result.current.toInt(),
            pageSize = result.size.toInt()
        )
    }

    fun findTask(taskId: Long): Map<String, Any?>? =
        jdbcTemplate.query(
            "SELECT id, status, file_name, result_json, error_message, create_time, update_time " +
                "FROM import_task WHERE id = ? AND task_type = ?",
            { rs, _ ->
                mapOf(
                    "id" to rs.getLong("id"),
                    "status" to rs.getString("status"),
                    "fileName" to rs.getString("file_name").orEmpty(),
                    "resultJson" to rs.getString("result_json"),
                    "errorMessage" to rs.getString("error_message"),
                    "createTime" to rs.getTimestamp("create_time")?.toLocalDateTime()?.format(dateTimeFmt),
                    "updateTime" to rs.getTimestamp("update_time")?.toLocalDateTime()?.format(dateTimeFmt)
                )
            },
            taskId,
            com.soofashion.mpts.common.mq.AsyncImportTypes.JST_ORDER
        ).firstOrNull()

    fun recentTasks(limit: Int = 10): List<Map<String, Any?>> =
        jdbcTemplate.query(
            "SELECT id, status, file_name, result_json, error_message, create_time, update_time " +
                "FROM import_task WHERE task_type = ? ORDER BY id DESC LIMIT ?",
            { rs, _ ->
                mapOf(
                    "id" to rs.getLong("id"),
                    "status" to rs.getString("status"),
                    "fileName" to rs.getString("file_name").orEmpty(),
                    "resultJson" to rs.getString("result_json"),
                    "errorMessage" to rs.getString("error_message"),
                    "createTime" to rs.getTimestamp("create_time")?.toLocalDateTime()?.format(dateTimeFmt),
                    "updateTime" to rs.getTimestamp("update_time")?.toLocalDateTime()?.format(dateTimeFmt)
                )
            },
            com.soofashion.mpts.common.mq.AsyncImportTypes.JST_ORDER,
            limit.coerceIn(1, 50)
        )

    /** 平台站点 / 状态 / 店铺名称下拉选项（保持去重后的自然顺序） */
    fun filterOptions(): Map<String, List<String>> = mapOf(
        "platformSites" to jdbcTemplate.queryForList(
            "SELECT DISTINCT platform_site FROM jst_order " +
                "WHERE platform_site IS NOT NULL AND platform_site <> '' ORDER BY platform_site",
            String::class.java
        ),
        "statuses" to jdbcTemplate.queryForList(
            "SELECT DISTINCT status FROM jst_order " +
                "WHERE status IS NOT NULL AND status <> '' ORDER BY status",
            String::class.java
        ),
        "shopNames" to jdbcTemplate.queryForList(
            "SELECT DISTINCT shop_name FROM jst_order " +
                "WHERE shop_name IS NOT NULL AND shop_name <> '' ORDER BY shop_name",
            String::class.java
        )
    )

    private fun applyFilter(wrapper: QueryWrapper<JstOrderEntity>, filter: JstOrderFilter) {
        if (filter.field.isBlank()) return
        val column = COLUMNS[filter.field]
            ?: throw IllegalArgumentException("不支持的筛选字段：${filter.field}")
        val op = filter.op.lowercase()
        val values = filter.values.map { it.trim() }.filter { it.isNotEmpty() }
        if (values.isEmpty()) return

        when (op) {
            "contains", "like" -> {
                // 批量筛选：多个值之间是 OR，而不是只取第一个
                wrapper.and { nested ->
                    values.forEachIndexed { index, value ->
                        if (index == 0) nested.like(column, value)
                        else nested.or().like(column, value)
                    }
                }
            }

            "eq" -> {
                if (DATE_FIELDS.contains(filter.field)) {
                    wrapper.eq(column, parseDateTime(values.first()))
                } else if (NUMBER_FIELDS.contains(filter.field)) {
                    wrapper.eq(column, parseNumber(filter.field, values.first()))
                } else {
                    wrapper.eq(column, values.first())
                }
            }

            "in" -> {
                require(values.size <= MAX_IN_VALUES) { "批量筛选单次最多 $MAX_IN_VALUES 个值" }
                when {
                    DATE_FIELDS.contains(filter.field) ->
                        wrapper.`in`(column, values.map { parseDateTime(it) })

                    NUMBER_FIELDS.contains(filter.field) ->
                        wrapper.`in`(column, values.map { parseNumber(filter.field, it) })

                    else -> wrapper.`in`(column, values)
                }
            }

            "between" -> {
                val start = values.getOrNull(0)
                val end = values.getOrNull(1)
                if (!start.isNullOrBlank() && !end.isNullOrBlank()) {
                    if (DATE_FIELDS.contains(filter.field)) {
                        wrapper.between(column, parseDateTime(start), parseEndDateTime(end))
                    } else if (NUMBER_FIELDS.contains(filter.field)) {
                        wrapper.between(column, parseNumber(filter.field, start), parseNumber(filter.field, end))
                    } else {
                        wrapper.between(column, start, end)
                    }
                } else if (!start.isNullOrBlank()) {
                    gte(wrapper, filter.field, column, start)
                } else if (!end.isNullOrBlank()) {
                    lte(wrapper, filter.field, column, end)
                }
            }

            "gte" -> gte(wrapper, filter.field, column, values.first())
            "lte" -> lte(wrapper, filter.field, column, values.first())
            else -> throw IllegalArgumentException("不支持的筛选操作：${filter.op}")
        }
    }

    private fun gte(
        wrapper: QueryWrapper<JstOrderEntity>,
        field: String,
        column: String,
        value: String
    ) {
        when {
            DATE_FIELDS.contains(field) -> wrapper.ge(column, parseDateTime(value))
            NUMBER_FIELDS.contains(field) -> wrapper.ge(column, parseNumber(field, value))
            else -> wrapper.ge(column, value)
        }
    }

    private fun lte(
        wrapper: QueryWrapper<JstOrderEntity>,
        field: String,
        column: String,
        value: String
    ) {
        when {
            DATE_FIELDS.contains(field) -> wrapper.le(column, parseEndDateTime(value))
            NUMBER_FIELDS.contains(field) -> wrapper.le(column, parseNumber(field, value))
            else -> wrapper.le(column, value)
        }
    }

    private fun parseNumber(field: String, value: String): Any {
        val cleaned = value.replace(",", "").trim()
        return if (field == "quantity") {
            cleaned.toIntOrNull() ?: throw IllegalArgumentException("数量需为整数：$value")
        } else {
            cleaned.toBigDecimalOrNull() ?: throw IllegalArgumentException("金额需为数字：$value")
        }
    }

    private fun parseDateTime(value: String): LocalDateTime {
        val text = value.trim()
        return runCatching {
            LocalDateTime.parse(text, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        }.recoverCatching {
            LocalDateTime.parse(text, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        }.recoverCatching {
            LocalDateTime.parse(text, DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))
        }.recoverCatching {
            LocalDate.parse(text, DateTimeFormatter.ofPattern("yyyy-MM-dd")).atStartOfDay()
        }.getOrElse {
            throw IllegalArgumentException("日期格式应为 yyyy-MM-dd 或 yyyy-MM-dd HH:mm:ss：$value")
        }
    }

    private fun parseEndDateTime(value: String): LocalDateTime {
        val text = value.trim()
        return if (text.length == 10) {
            LocalDate.parse(text, DateTimeFormatter.ofPattern("yyyy-MM-dd")).atTime(23, 59, 59)
        } else {
            parseDateTime(text)
        }
    }

    private fun JstOrderEntity.toRow(): JstOrderRowVO = JstOrderRowVO(
        id = id,
        internalOrderNo = internalOrderNo,
        onlineOrderNo = onlineOrderNo,
        shopCode = shopCode,
        shopName = shopName,
        shopShortName = shopShortName,
        orderTime = orderTime?.format(dateTimeFmt),
        buyerAccount = buyerAccount,
        status = status,
        platformSite = platformSite,
        paymentTime = paymentTime?.format(dateTimeFmt),
        osn = osn,
        shipTime = shipTime?.format(dateTimeFmt),
        productCode = productCode,
        quantity = quantity,
        unitPrice = unitPrice?.toPlainString(),
        storeName = storeName,
        productAmount = productAmount?.toPlainString(),
        payableAmount = payableAmount?.toPlainString(),
        paidAmount = paidAmount?.toPlainString(),
        deductionAmount = deductionAmount?.toPlainString(),
        subOrderNo = subOrderNo,
        nationalCode = nationalCode,
        onlineSubOrderNo = onlineSubOrderNo,
        supplier = supplier,
        originalOnlineOrderNo = originalOnlineOrderNo,
        brand = brand,
        productName = productName,
        colorSpec = colorSpec,
        originalPrice = originalPrice?.toPlainString()
    )

    companion object {
        private const val MAX_IN_VALUES = 5000

        private val COLUMNS = mapOf(
            "internalOrderNo" to "internal_order_no",
            "onlineOrderNo" to "online_order_no",
            "shopCode" to "shop_code",
            "shopName" to "shop_name",
            "shopShortName" to "shop_short_name",
            "orderTime" to "order_time",
            "buyerAccount" to "buyer_account",
            "status" to "status",
            "platformSite" to "platform_site",
            "paymentTime" to "payment_time",
            "osn" to "osn",
            "shipTime" to "ship_time",
            "productCode" to "product_code",
            "quantity" to "quantity",
            "unitPrice" to "unit_price",
            "storeName" to "store_name",
            "productAmount" to "product_amount",
            "payableAmount" to "payable_amount",
            "paidAmount" to "paid_amount",
            "deductionAmount" to "deduction_amount",
            "subOrderNo" to "sub_order_no",
            "nationalCode" to "national_code",
            "onlineSubOrderNo" to "online_sub_order_no",
            "supplier" to "supplier",
            "originalOnlineOrderNo" to "original_online_order_no",
            "brand" to "brand",
            "productName" to "product_name",
            "colorSpec" to "color_spec",
            "originalPrice" to "original_price"
        )

        private val DATE_FIELDS = setOf("orderTime", "paymentTime", "shipTime")
        private val NUMBER_FIELDS =
            setOf("quantity", "unitPrice", "productAmount", "payableAmount", "paidAmount", "deductionAmount", "originalPrice")
    }
}
