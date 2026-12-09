package com.soofashion.mpts.module.automation.service

import com.soofashion.mpts.module.automation.dto.AutomationDatasetField
import com.soofashion.mpts.module.automation.dto.AutomationDatasetFilter
import com.soofashion.mpts.module.automation.dto.AutomationDatasetInfo
import com.soofashion.mpts.module.automation.dto.AutomationFilterCondition
import com.soofashion.mpts.module.automation.dto.AutomationFilterExpr
import com.soofashion.mpts.module.automation.dto.AutomationFilterGroup
import com.soofashion.mpts.module.automation.dto.AutomationFilterLeaf
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Service

/**
 * 自动化「获取站内数据」数据集：白名单字段 + 参数化查询，条件由流程运行时解析。
 * 支持每个数据集自选返回字段（fields）、排序（sortField/sortDir），聚合列走 HAVING。
 */
@Service
class AutomationDatasetService(
    private val jdbc: NamedParameterJdbcTemplate
) {
    private data class FilterSpec(
        val key: String,
        val label: String,
        val type: String,
        val ops: List<String>,
        val placeholder: String = "",
        val having: Boolean = false
    )

    private data class DatasetSpec(
        val key: String,
        val name: String,
        val description: String,
        val baseSql: String,
        val filterColumns: Map<String, String>,
        val filters: List<FilterSpec>,
        val fields: List<Pair<String, String>>,
        val groupBy: String = "",
        val orderBy: String = ""
    )

    private val textOps = listOf("eq", "ne", "like", "not_like", "in", "not_in", "is_null", "is_not_null")
    private val numberOps = listOf("eq", "ne", "gt", "gte", "lt", "lte", "between", "in", "not_in", "is_null", "is_not_null")
    private val dateOps = listOf("eq", "ne", "gt", "gte", "lt", "lte", "between", "is_null", "is_not_null")

    private val datasets: LinkedHashMap<String, DatasetSpec> = linkedMapOf(
        "product" to DatasetSpec(
            key = "product",
            name = "商品资料",
            description = "按款号/货号/品类/供应商等筛选商品主数据",
            baseSql = """
                SELECT p.product_code, p.spu_id, p.osn, p.msn, p.name, p.category,
                       p.brand_sn, p.brand_name, p.supplier, p.supplier_code, p.seasons,
                       p.market_price, p.sale_price, p.status, p.replenishable,
                       p.lead_time_days, p.replenish_moq, p.creator,
                       p.create_time, p.update_time
                FROM product p WHERE 1=1
            """,
            filterColumns = mapOf(
                "osn" to "p.osn",
                "msn" to "p.msn",
                "product_code" to "p.product_code",
                "spu_id" to "p.spu_id",
                "name" to "p.name",
                "category" to "p.category",
                "brand_sn" to "p.brand_sn",
                "brand_name" to "p.brand_name",
                "supplier" to "p.supplier",
                "supplier_code" to "p.supplier_code",
                "seasons" to "p.seasons",
                "status" to "p.status",
                "replenishable" to "p.replenishable",
                "lead_time_days" to "p.lead_time_days",
                "replenish_moq" to "p.replenish_moq",
                "creator" to "p.creator",
                "market_price" to "p.market_price",
                "sale_price" to "p.sale_price",
                "create_time" to "p.create_time",
                "update_time" to "p.update_time"
            ),
            filters = listOf(
                FilterSpec("osn", "款号", "text", textOps),
                FilterSpec("msn", "货号", "text", textOps),
                FilterSpec("product_code", "商品编码", "text", textOps),
                FilterSpec("spu_id", "SPU-ID", "text", textOps),
                FilterSpec("name", "商品名称", "text", listOf("like", "not_like", "eq", "ne", "in", "not_in", "is_null", "is_not_null")),
                FilterSpec("category", "三级品类", "text", listOf("eq", "ne", "like", "not_like", "in", "not_in", "is_null", "is_not_null")),
                FilterSpec("brand_sn", "品牌编码", "text", textOps),
                FilterSpec("brand_name", "品牌", "text", listOf("eq", "ne", "like", "not_like", "in", "not_in", "is_null", "is_not_null")),
                FilterSpec("supplier", "供应商", "text", listOf("eq", "ne", "like", "not_like", "in", "not_in", "is_null", "is_not_null")),
                FilterSpec("supplier_code", "供应商编码", "text", textOps),
                FilterSpec("seasons", "季节", "text", listOf("eq", "ne", "in", "not_in", "is_null", "is_not_null")),
                FilterSpec("status", "状态(1上架0下架)", "number", listOf("eq", "ne", "in", "not_in", "is_null", "is_not_null")),
                FilterSpec("replenishable", "可补货(1是0否)", "number", listOf("eq", "ne")),
                FilterSpec("lead_time_days", "备货天数", "number", listOf("eq", "ne", "gt", "gte", "lt", "lte", "between")),
                FilterSpec("replenish_moq", "起订量", "number", listOf("eq", "ne", "gt", "gte", "lt", "lte", "between")),
                FilterSpec("creator", "创建人", "text", textOps),
                FilterSpec("market_price", "市场价", "number", numberOps),
                FilterSpec("sale_price", "销售价", "number", numberOps),
                FilterSpec("create_time", "创建时间", "date", dateOps),
                FilterSpec("update_time", "更新时间", "date", dateOps)
            ),
            fields = listOf(
                "product_code" to "商品编码", "spu_id" to "SPU-ID", "osn" to "款号", "msn" to "货号",
                "name" to "商品名称", "category" to "三级品类", "brand_sn" to "品牌编码",
                "brand_name" to "品牌", "supplier" to "供应商", "supplier_code" to "供应商编码",
                "seasons" to "季节", "market_price" to "市场价", "sale_price" to "销售价",
                "status" to "状态", "replenishable" to "可补货", "lead_time_days" to "备货天数",
                "replenish_moq" to "起订量", "creator" to "创建人",
                "create_time" to "创建时间", "update_time" to "更新时间"
            ),
            orderBy = " ORDER BY p.update_time DESC"
        ),
        "sku" to DatasetSpec(
            key = "sku",
            name = "商品SKU/条码",
            description = "按款号/货号/条码/颜色/尺码筛选 SKU，含成本与底价",
            baseSql = """
                SELECT k.osn, k.msn, k.product_code, k.sku_id, k.barcode, k.color, k.size,
                       k.market_price, k.sale_price, k.cost_price, k.floor_price,
                       k.stock, k.locked_stock, k.replenishable, k.status,
                       k.creator, k.create_time, k.update_time
                FROM product_sku k WHERE 1=1
            """,
            filterColumns = mapOf(
                "osn" to "k.osn", "msn" to "k.msn", "product_code" to "k.product_code",
                "sku_id" to "k.sku_id", "barcode" to "k.barcode", "color" to "k.color",
                "size" to "k.size", "market_price" to "k.market_price", "sale_price" to "k.sale_price",
                "cost_price" to "k.cost_price", "floor_price" to "k.floor_price",
                "stock" to "k.stock", "locked_stock" to "k.locked_stock",
                "replenishable" to "k.replenishable", "status" to "k.status",
                "creator" to "k.creator", "create_time" to "k.create_time", "update_time" to "k.update_time"
            ),
            filters = listOf(
                FilterSpec("osn", "款号", "text", textOps),
                FilterSpec("msn", "货号", "text", textOps),
                FilterSpec("product_code", "商品编码", "text", textOps),
                FilterSpec("sku_id", "SKU-ID", "text", textOps),
                FilterSpec("barcode", "条码", "text", textOps),
                FilterSpec("color", "颜色", "text", listOf("eq", "ne", "like", "not_like", "in", "not_in")),
                FilterSpec("size", "尺码", "text", listOf("eq", "ne", "in", "not_in")),
                FilterSpec("market_price", "市场价", "number", numberOps),
                FilterSpec("sale_price", "销售价", "number", numberOps),
                FilterSpec("cost_price", "含税成本", "number", numberOps),
                FilterSpec("floor_price", "唯品会底价", "number", numberOps),
                FilterSpec("stock", "库存", "number", numberOps),
                FilterSpec("locked_stock", "锁定库存", "number", numberOps),
                FilterSpec("replenishable", "可补货(1是0否)", "number", listOf("eq", "ne")),
                FilterSpec("status", "状态(1启用0停用)", "number", listOf("eq", "ne", "in", "not_in")),
                FilterSpec("creator", "创建人", "text", textOps),
                FilterSpec("create_time", "创建时间", "date", dateOps),
                FilterSpec("update_time", "更新时间", "date", dateOps)
            ),
            fields = listOf(
                "osn" to "款号", "msn" to "货号", "product_code" to "商品编码", "sku_id" to "SKU-ID",
                "barcode" to "条码", "color" to "颜色", "size" to "尺码",
                "market_price" to "市场价", "sale_price" to "销售价", "cost_price" to "含税成本",
                "floor_price" to "唯品会底价", "stock" to "库存", "locked_stock" to "锁定库存",
                "replenishable" to "可补货", "status" to "状态", "creator" to "创建人",
                "create_time" to "创建时间", "update_time" to "更新时间"
            ),
            orderBy = " ORDER BY k.osn, k.color, k.size"
        ),
        "box_stock" to DatasetSpec(
            key = "box_stock",
            name = "箱及仓位库存",
            description = "按条码汇总的净库存（数量-预占，负数按0），可按仓库/箱号/仓位/批次筛选",
            baseSql = """
                SELECT product_code AS barcode, MAX(product_name) AS product_name,
                       MAX(stock_type) AS stock_type, MAX(warehouse_name) AS warehouse_name,
                       MAX(supplier_name) AS supplier_name, MAX(style_code) AS style_code,
                       MAX(color_spec) AS color_spec,
                       COALESCE(SUM(GREATEST(quantity - reserved_qty, 0)), 0) AS stock,
                       SUM(quantity) AS quantity, SUM(reserved_qty) AS reserved_qty,
                       COALESCE(SUM(amount), 0) AS amount,
                       COUNT(*) AS box_count
                FROM warehouse_box_stock WHERE 1=1
            """,
            filterColumns = mapOf(
                "stock_type" to "stock_type",
                "box_no" to "box_no",
                "product_code" to "product_code",
                "style_code" to "style_code",
                "supplier_style_no" to "supplier_style_no",
                "supplier_product_code" to "supplier_product_code",
                "product_name" to "product_name",
                "color_spec" to "color_spec",
                "location" to "location",
                "location_group" to "location_group",
                "warehouse_name" to "warehouse_name",
                "supplier_name" to "supplier_name",
                "batch_no" to "batch_no",
                "imported_at" to "imported_at",
                "stock" to "stock",
                "quantity" to "quantity",
                "reserved_qty" to "reserved_qty",
                "amount" to "amount",
                "box_count" to "box_count"
            ),
            filters = listOf(
                FilterSpec("stock_type", "库存类型", "text", listOf("eq", "ne", "in", "not_in")),
                FilterSpec("box_no", "箱号", "text", textOps),
                FilterSpec("product_code", "条码/商品编码", "text", textOps),
                FilterSpec("style_code", "款号", "text", textOps),
                FilterSpec("supplier_style_no", "供应商款号", "text", textOps),
                FilterSpec("supplier_product_code", "供应商货号", "text", textOps),
                FilterSpec("product_name", "商品名称", "text", listOf("like", "not_like", "eq", "ne")),
                FilterSpec("color_spec", "颜色规格", "text", listOf("eq", "ne", "like", "not_like")),
                FilterSpec("location", "仓位", "text", textOps),
                FilterSpec("location_group", "库区", "text", textOps),
                FilterSpec("warehouse_name", "仓库", "text", listOf("eq", "ne", "like", "not_like", "in", "not_in")),
                FilterSpec("supplier_name", "供应商", "text", listOf("eq", "ne", "like", "not_like", "in", "not_in")),
                FilterSpec("batch_no", "批次号", "text", textOps),
                FilterSpec("imported_at", "导入时间", "date", dateOps),
                FilterSpec("stock", "净库存", "number", numberOps, having = true),
                FilterSpec("quantity", "入库数量", "number", numberOps, having = true),
                FilterSpec("reserved_qty", "预占数量", "number", numberOps, having = true),
                FilterSpec("amount", "金额", "number", numberOps, having = true),
                FilterSpec("box_count", "箱数", "number", numberOps, having = true)
            ),
            fields = listOf(
                "barcode" to "条码", "product_name" to "商品名称", "stock_type" to "库存类型",
                "warehouse_name" to "仓库", "supplier_name" to "供应商", "style_code" to "款号",
                "color_spec" to "颜色规格", "stock" to "净库存", "quantity" to "入库数量",
                "reserved_qty" to "预占数量", "amount" to "金额", "box_count" to "箱数"
            ),
            groupBy = " GROUP BY product_code",
            orderBy = " ORDER BY stock DESC"
        ),
        "cloud_stock" to DatasetSpec(
            key = "cloud_stock",
            name = "云仓库存",
            description = "云仓分仓可售库存（barcode × branch）",
            baseSql = """
                SELECT barcode, product_name, brand_name, branch_name, available_stock,
                       south_return_stock, east_return_stock, batch_no, imported_at, imported_by
                FROM cloud_warehouse_stock WHERE 1=1
            """,
            filterColumns = mapOf(
                "barcode" to "barcode", "branch_name" to "branch_name",
                "product_name" to "product_name", "brand_name" to "brand_name",
                "available_stock" to "available_stock",
                "south_return_stock" to "south_return_stock",
                "east_return_stock" to "east_return_stock",
                "batch_no" to "batch_no", "imported_at" to "imported_at",
                "imported_by" to "imported_by"
            ),
            filters = listOf(
                FilterSpec("barcode", "条码", "text", textOps),
                FilterSpec("branch_name", "分仓", "text", listOf("eq", "ne", "like", "not_like", "in", "not_in")),
                FilterSpec("product_name", "商品名称", "text", listOf("like", "not_like", "eq", "ne")),
                FilterSpec("brand_name", "品牌", "text", listOf("eq", "ne", "like", "not_like", "in", "not_in")),
                FilterSpec("available_stock", "可售库存", "number", numberOps),
                FilterSpec("south_return_stock", "华南客退可售", "number", numberOps),
                FilterSpec("east_return_stock", "华东客退可售", "number", numberOps),
                FilterSpec("batch_no", "批次号", "text", textOps),
                FilterSpec("imported_at", "导入时间", "date", dateOps),
                FilterSpec("imported_by", "导入人", "text", textOps)
            ),
            fields = listOf(
                "barcode" to "条码", "product_name" to "商品名称", "brand_name" to "品牌",
                "branch_name" to "分仓", "available_stock" to "可售库存",
                "south_return_stock" to "华南客退可售", "east_return_stock" to "华东客退可售",
                "batch_no" to "批次号", "imported_at" to "导入时间", "imported_by" to "导入人"
            ),
            orderBy = " ORDER BY available_stock DESC"
        ),
        "jst_order" to DatasetSpec(
            key = "jst_order",
            name = "聚水潭订单",
            description = "按下单/付款/发货时间、平台、店铺、状态、款号等筛选订单明细",
            baseSql = """
                SELECT internal_order_no, online_order_no, sub_order_no, order_time, payment_time,
                       ship_time, shop_code, shop_name, store_name, platform_site, status,
                       buyer_account, osn, product_code, national_code, product_name,
                       color_spec, brand, quantity, unit_price, original_price,
                       product_amount, supplier
                FROM jst_order WHERE 1=1
            """,
            filterColumns = mapOf(
                "order_time" to "order_time", "payment_time" to "payment_time", "ship_time" to "ship_time",
                "platform_site" to "platform_site", "shop_code" to "shop_code",
                "shop_name" to "shop_name", "store_name" to "store_name",
                "status" to "status", "buyer_account" to "buyer_account",
                "osn" to "osn", "product_code" to "product_code",
                "national_code" to "national_code",
                "product_name" to "product_name", "brand" to "brand",
                "color_spec" to "color_spec", "supplier" to "supplier",
                "sub_order_no" to "sub_order_no",
                "quantity" to "quantity", "unit_price" to "unit_price",
                "original_price" to "original_price",
                "product_amount" to "product_amount"
            ),
            filters = listOf(
                FilterSpec("order_time", "下单时间", "date", dateOps),
                FilterSpec("payment_time", "付款时间", "date", dateOps),
                FilterSpec("ship_time", "发货时间", "date", dateOps),
                FilterSpec("platform_site", "平台站点", "text", listOf("eq", "ne", "like", "not_like", "in", "not_in")),
                FilterSpec("shop_code", "店铺编码", "text", textOps),
                FilterSpec("shop_name", "店铺", "text", listOf("eq", "ne", "like", "not_like", "in", "not_in")),
                FilterSpec("store_name", "门店", "text", listOf("eq", "ne", "like", "not_like")),
                FilterSpec("status", "订单状态", "text", listOf("eq", "ne", "in", "not_in")),
                FilterSpec("buyer_account", "买家账号", "text", textOps),
                FilterSpec("osn", "款号", "text", textOps),
                FilterSpec("product_code", "商品编码/条码", "text", textOps),
                FilterSpec("national_code", "国标码", "text", textOps),
                FilterSpec("product_name", "商品名称", "text", listOf("like", "not_like", "eq", "ne")),
                FilterSpec("brand", "品牌", "text", listOf("eq", "ne", "like", "not_like")),
                FilterSpec("color_spec", "颜色规格", "text", listOf("eq", "ne", "like", "not_like")),
                FilterSpec("supplier", "供应商", "text", listOf("eq", "ne", "like", "not_like", "in", "not_in")),
                FilterSpec("sub_order_no", "子订单号", "text", textOps),
                FilterSpec("quantity", "数量", "number", numberOps),
                FilterSpec("unit_price", "单价", "number", numberOps),
                FilterSpec("original_price", "原价", "number", numberOps),
                FilterSpec("product_amount", "商品金额", "number", numberOps)
            ),
            fields = listOf(
                "internal_order_no" to "内部订单号", "online_order_no" to "线上订单号",
                "sub_order_no" to "子订单号", "order_time" to "下单时间", "payment_time" to "付款时间",
                "ship_time" to "发货时间", "shop_code" to "店铺编码", "shop_name" to "店铺",
                "store_name" to "门店", "platform_site" to "平台站点", "status" to "状态",
                "buyer_account" to "买家账号", "osn" to "款号", "product_code" to "商品编码",
                "national_code" to "国标码", "product_name" to "商品名称", "color_spec" to "颜色规格",
                "brand" to "品牌", "quantity" to "数量", "unit_price" to "单价",
                "original_price" to "原价", "product_amount" to "商品金额", "supplier" to "供应商"
            ),
            orderBy = " ORDER BY order_time DESC"
        ),
        "compass_sales" to DatasetSpec(
            key = "compass_sales",
            name = "罗盘销售（按货号汇总）",
            description = "按统计区间汇总货号销售/流量/退款，可再按品类/品牌/状态筛选",
            baseSql = """
                SELECT msn, MAX(osn) AS osn, MAX(product_name) AS product_name,
                       MAX(category_name) AS category_name, MAX(brand_name) AS brand_name,
                       MAX(product_status) AS product_status,
                       SUM(sales_qty) AS sales_qty, SUM(sales_amount) AS sales_amount,
                       SUM(detail_uv) AS detail_uv, SUM(exposure_uv) AS exposure_uv,
                       SUM(customer_count) AS customer_count,
                       SUM(brand_new_customer_count) AS brand_new_customer_count,
                       SUM(favorite_count) AS favorite_count, SUM(cart_uv) AS cart_uv,
                       SUM(interest_count) AS interest_count,
                       SUM(reject_qty) AS reject_qty, SUM(reject_amount) AS reject_amount,
                       SUM(on_sale_stock) AS on_sale_stock
                FROM compass_sku_sales WHERE 1=1
            """,
            filterColumns = mapOf(
                "stat_date" to "stat_date", "msn" to "msn", "osn" to "osn",
                "category_name" to "category_name", "brand_name" to "brand_name",
                "product_name" to "product_name", "product_status" to "product_status",
                "goods_type" to "goods_type",
                "sales_qty" to "sales_qty", "sales_amount" to "sales_amount",
                "detail_uv" to "detail_uv", "exposure_uv" to "exposure_uv",
                "customer_count" to "customer_count",
                "favorite_count" to "favorite_count", "cart_uv" to "cart_uv",
                "interest_count" to "interest_count",
                "reject_qty" to "reject_qty", "reject_amount" to "reject_amount",
                "on_sale_stock" to "on_sale_stock"
            ),
            filters = listOf(
                FilterSpec("stat_date", "统计日期", "date", listOf("between", "gte", "lte", "eq", "ne")),
                FilterSpec("msn", "货号", "text", textOps),
                FilterSpec("osn", "款号", "text", textOps),
                FilterSpec("category_name", "三级品类", "text", listOf("eq", "ne", "like", "not_like", "in", "not_in")),
                FilterSpec("brand_name", "品牌", "text", listOf("eq", "ne", "like", "not_like", "in", "not_in")),
                FilterSpec("product_name", "商品名称", "text", listOf("like", "not_like", "eq", "ne")),
                FilterSpec("product_status", "商品状态", "text", listOf("eq", "ne", "in", "not_in")),
                FilterSpec("goods_type", "商品类型", "text", listOf("eq", "ne", "in", "not_in")),
                FilterSpec("sales_qty", "销量", "number", numberOps, having = true),
                FilterSpec("sales_amount", "销售额", "number", numberOps, having = true),
                FilterSpec("detail_uv", "商详UV", "number", numberOps, having = true),
                FilterSpec("exposure_uv", "曝光UV", "number", numberOps, having = true),
                FilterSpec("customer_count", "客户数", "number", numberOps, having = true),
                FilterSpec("favorite_count", "收藏数", "number", numberOps, having = true),
                FilterSpec("cart_uv", "加购UV", "number", numberOps, having = true),
                FilterSpec("interest_count", "兴趣数", "number", numberOps, having = true),
                FilterSpec("reject_qty", "退货数量", "number", numberOps, having = true),
                FilterSpec("reject_amount", "退货金额", "number", numberOps, having = true),
                FilterSpec("on_sale_stock", "在售库存", "number", numberOps, having = true)
            ),
            fields = listOf(
                "msn" to "货号", "osn" to "款号", "product_name" to "商品名称",
                "category_name" to "三级品类", "brand_name" to "品牌", "product_status" to "商品状态",
                "sales_qty" to "销量", "sales_amount" to "销售额", "detail_uv" to "商详UV",
                "exposure_uv" to "曝光UV", "customer_count" to "客户数",
                "brand_new_customer_count" to "品牌新客数", "favorite_count" to "收藏数",
                "cart_uv" to "加购UV", "interest_count" to "兴趣数", "reject_qty" to "退货数量",
                "reject_amount" to "退货金额", "on_sale_stock" to "在售库存"
            ),
            groupBy = " GROUP BY msn",
            orderBy = " ORDER BY sales_amount DESC"
        )
    )

    fun listDatasets(): List<AutomationDatasetInfo> = datasets.values.map { d ->
        AutomationDatasetInfo(
            key = d.key,
            name = d.name,
            description = d.description,
            fields = d.fields.map { AutomationDatasetField(it.first, it.second) },
            filters = d.filters.map {
                AutomationDatasetFilter(it.key, it.label, it.type, it.ops, emptyList(), it.placeholder)
            }
        )
    }

    /**
     * @param filter    条件表达式树（条件 + 条件组，支持与/或，多值条件自动展开为 IN / 多重 LIKE）
     * @param fields    需要返回的列（白名单子集，空表示全部）
     * @param sortField 排序字段（fields 中的 alias，白名单）
     * @param sortDir   asc / desc
     */
    fun query(
        datasetKey: String,
        filter: AutomationFilterExpr?,
        limit: Int = 500,
        fields: List<String>? = null,
        sortField: String? = null,
        sortDir: String? = null
    ): List<Map<String, Any?>> {
        val spec = datasets[datasetKey] ?: throw IllegalArgumentException("未知数据集：$datasetKey")
        val params = HashMap<String, Any?>()
        val where = StringBuilder()
        val having = StringBuilder()
        if (filter != null) {
            val rendered = renderExpr(filter, spec, ExprContext(params))
            if (rendered.where != null) where.append(" AND (").append(rendered.where).append(")")
            if (rendered.having != null) having.append(" AND (").append(rendered.having).append(")")
        }
        val orderColumn = sortField?.takeIf { it.isNotBlank() }?.also { sf ->
            require(spec.fields.any { it.first == sf }) {
                "数据集 ${spec.name} 不支持排序字段：$sf"
            }
        }
        val orderClause = if (orderColumn != null) {
            val direction = if ("asc".equals(sortDir, ignoreCase = true)) "ASC" else "DESC"
            " ORDER BY $orderColumn $direction"
        } else spec.orderBy
        val safeLimit = limit.coerceIn(1, 5000)
        val sql = buildString {
            append(spec.baseSql)
            append(where)
            append(spec.groupBy)
            if (having.isNotEmpty()) append(" HAVING 1=1").append(having)
            append(orderClause)
            append(" LIMIT $safeLimit")
        }
        val rows = jdbc.queryForList(sql, params)
        val wanted = fields?.filter { it.isNotBlank() }?.toSet().orEmpty()
        if (wanted.isEmpty()) return rows
        val allowed = spec.fields.map { it.first }.toSet()
        val selected = wanted.filter { it in allowed }
        if (selected.isEmpty()) return rows
        return rows.map { row ->
            val result = LinkedHashMap<String, Any?>()
            selected.forEach { key -> result[key] = row[key] ?: row[key.lowercase()] }
            result
        }
    }

    private class ExprContext(val params: MutableMap<String, Any?>) {
        private var seq = 0
        fun nextKey(): String = "f${seq++}"
    }

    private data class Rendered(val where: String? = null, val having: String? = null)

    /** 组合节点：AND 可跨 WHERE/HAVING 拆开执行；OR 必须同处一个区段，否则语义会漂移 */
    private fun renderExpr(node: AutomationFilterExpr, spec: DatasetSpec, ctx: ExprContext): Rendered {
        return when (node) {
            is AutomationFilterLeaf -> renderLeaf(node.condition, spec, ctx)
            is AutomationFilterGroup -> {
                val parts = node.children.map { renderExpr(it, spec, ctx) }
                if (node.logic.equals("OR", ignoreCase = true)) {
                    val filled = parts.filter { it.where != null || it.having != null }
                    if (filled.isEmpty()) return Rendered()
                    val hasWhere = filled.any { it.where != null }
                    val hasHaving = filled.any { it.having != null }
                    if (hasWhere && hasHaving) {
                        throw IllegalArgumentException(
                            "「或」组合不能同时包含普通字段与聚合字段（库存/销量等），请拆成「与」条件组"
                        )
                    }
                    return if (hasWhere) {
                        Rendered(where = "(" + filled.joinToString(" OR ") { it.where!! } + ")")
                    } else {
                        Rendered(having = "(" + filled.joinToString(" OR ") { it.having!! } + ")")
                    }
                }
                val w = parts.mapNotNull { it.where }.joinToString(" AND ")
                val h = parts.mapNotNull { it.having }.joinToString(" AND ")
                Rendered(
                    where = w.ifBlank { null }?.let { "($it)" },
                    having = h.ifBlank { null }?.let { "($it)" }
                )
            }
        }
    }

    private fun renderLeaf(cond: AutomationFilterCondition, spec: DatasetSpec, ctx: ExprContext): Rendered {
        val op = cond.op.lowercase()
        val values = normalizeValues(cond.value)
        if (op != "is_null" && op != "is_not_null" && values.isEmpty()) return Rendered()
        val expr = spec.filterColumns[cond.field]
            ?: throw IllegalArgumentException("数据集 ${spec.name} 不支持筛选字段：${cond.field}")
        val meta = spec.filters.firstOrNull { it.key == cond.field }
            ?: throw IllegalArgumentException("数据集 ${spec.name} 不支持筛选字段：${cond.field}")
        if (op !in meta.ops) {
            throw IllegalArgumentException("字段 ${meta.label} 不支持操作符：${cond.op}")
        }
        val key = ctx.nextKey()
        val sql = when (op) {
            "is_null" -> "$expr IS NULL"
            "is_not_null" -> "$expr IS NOT NULL"
            "eq", "ne" -> if (values.size > 1) {
                ctx.params[key] = values
                "$expr ${if (op == "eq") "IN" else "NOT IN"} (:$key)"
            } else {
                ctx.params[key] = values[0]
                "$expr ${if (op == "eq") "=" else "<>"} :$key"
            }
            "gt", "gte", "lt", "lte" -> {
                ctx.params[key] = values[0]
                val symbol = when (op) {
                    "gt" -> ">"; "gte" -> ">="; "lt" -> "<"; else -> "<="
                }
                "$expr $symbol :$key"
            }
            "like", "not_like" -> if (values.size > 1) {
                val glue = if (op == "like") " OR " else " AND "
                "(" + values.mapIndexed { i, v ->
                    ctx.params["${key}_$i"] = "%$v%"
                    "$expr ${if (op == "like") "LIKE" else "NOT LIKE"} :${key}_$i"
                }.joinToString(glue) + ")"
            } else {
                ctx.params[key] = "%${values[0]}%"
                "$expr ${if (op == "like") "LIKE" else "NOT LIKE"} :$key"
            }
            "in", "not_in" -> {
                ctx.params[key] = values
                "$expr ${if (op == "in") "IN" else "NOT IN"} (:$key)"
            }
            "between" -> {
                require(values.size >= 2) { "字段 ${meta.label} 的区间需要两个值" }
                ctx.params["${key}a"] = values[0]
                ctx.params["${key}b"] = values[1]
                "$expr >= :${key}a AND $expr <= :${key}b"
            }
            else -> throw IllegalArgumentException("字段 ${meta.label} 不支持操作符：${cond.op}")
        }
        return if (meta.having) Rendered(having = sql) else Rendered(where = sql)
    }

    /** 批量输入：逗号（中英文）或换行分隔；集合元素逐个再拆分 */
    private fun normalizeValues(raw: Any?): List<Any?> = when (raw) {
        null -> emptyList()
        is String -> splitValues(raw)
        is Collection<*> -> raw.flatMap { element ->
            when {
                element == null -> emptyList()
                element is String -> splitValues(element)
                else -> listOf(element)
            }
        }
        is Array<*> -> normalizeValues(raw.toList())
        else -> listOf(raw)
    }

    private fun splitValues(text: String): List<Any?> =
        text.split(',', '，', '\n', '\r').map { it.trim() }.filter { it.isNotEmpty() }
}
