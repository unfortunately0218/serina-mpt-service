package com.soofashion.mpts.module.aikucun.service

import com.soofashion.mpts.module.aikucun.client.AikucunClient
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import tools.jackson.databind.JsonNode
import java.util.concurrent.ConcurrentHashMap

/**
 * 类目/品牌/商品类型/类目属性服务，进程内 ConcurrentHashMap + TTL 缓存。
 *
 * 接口 method 已经真实联调核对（签名正确）：
 * - 品牌(35 aikucun.merchant.brand.list)：**POST**（GET 报 A0007）
 * - 可发布类目(37 aikucun.merchant.category.list)：**POST** 无参，返回一二类目
 * - 子类目(34 aikucun.category.descendant.list)：GET，必传二级 categoryCode
 * - 商品类型(247 aikucun.category.productType.list)：GET，必传三级 categoryCode（无参报 B0001）
 * - 类目属性(36 aikucun.category.property.list)：GET，入三级 categoryCode
 */
@Service
class AikucunCatalogService(
    private val client: AikucunClient,
    private val authService: AikucunAuthService
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 销售属性解析结果 */
    data class SalesProp(
        val propertyCode: String,
        val propertyName: String,
        val allowCustom: Boolean,
        val allowedValues: Set<String>
    )

    private data class CacheEntry(val expireAt: Long, val value: Any)
    private val cache = ConcurrentHashMap<String, CacheEntry>()
    private val ttlMs = 10 * 60 * 1000L

    private fun <T> cached(key: String, loader: () -> T): T {
        val now = System.currentTimeMillis()
        cache[key]?.let { if (it.expireAt > now) @Suppress("UNCHECKED_CAST") return it.value as T }
        val v = loader()
        cache[key] = CacheEntry(now + ttlMs, v as Any)
        return v
    }

    /** 品牌列表（POST，返回原始 data 数组节点） */
    fun listBrands(): JsonNode = cached("brands") {
        val node = client.jsonPost("aikucun.merchant.brand.list", emptyMap<String, String>(), authService.currentToken())
        extractList(node)
    }

    /** 商家可发布一二类目（POST 无参） */
    fun listCategories(): JsonNode = cached("cats") {
        val node = client.jsonPost("aikucun.merchant.category.list", emptyMap<String, String>(), authService.currentToken())
        extractList(node)
    }

    /** 子类目树（GET，必传二级 categoryCode） */
    fun listDescendantCategories(categoryCode: String): JsonNode {
        if (categoryCode.isBlank()) throw AikucunBizException("查询子类目需传 categoryCode")
        return cached("desc:$categoryCode") {
            val node = client.get(
                "aikucun.category.descendant.list",
                mapOf("categoryCode" to categoryCode),
                authService.currentToken()
            )
            extractList(node)
        }
    }

    /** 商品类型（GET，必传三级 categoryCode） */
    fun listProductTypes(categoryCode: String): JsonNode {
        if (categoryCode.isBlank()) throw AikucunBizException("查询商品类型需传三级 categoryCode")
        return cached("ptypes:$categoryCode") {
            val node = client.get(
                "aikucun.category.productType.list",
                mapOf("categoryCode" to categoryCode),
                authService.currentToken()
            )
            extractList(node)
        }
    }

    /** 类目属性（GET，入三级 categoryCode，返回完整属性 schema 数组） */
    fun listProperties(categoryCode: String): JsonNode {
        if (categoryCode.isBlank()) throw AikucunBizException("查询类目属性需传 categoryCode")
        return cached("props:$categoryCode") {
            val node = client.get(
                "aikucun.category.property.list",
                mapOf("categoryCode" to categoryCode),
                authService.currentToken()
            )
            extractList(node)
        }
    }

    /**
     * 解析颜色/尺码销售属性（propertyType=1）。
     * propertyName 含「颜色/色」识别颜色，含「尺码/码」识别尺码。
     */
    fun resolveSalesProps(categoryCode: String): Pair<SalesProp?, SalesProp?> {
        if (categoryCode.isBlank()) return null to null
        val props = try {
            listProperties(categoryCode)
        } catch (e: Exception) {
            log.warn("拉取类目属性失败 categoryCode={}: {}", categoryCode, e.message)
            return null to null
        }
        return resolveSalesPropsFromSchema(props)
    }

    /**
     * 从已获取的类目属性 schema 中解析颜色/尺码销售属性（避免重复 API 调用）
     */
    fun resolveSalesPropsFromSchema(props: JsonNode): Pair<SalesProp?, SalesProp?> {
        var color: SalesProp? = null
        var size: SalesProp? = null
        props.forEach { p ->
            val type = p.get("propertyType")?.asText()
            if (type != "1") return@forEach
            val code = p.get("propertyCode")?.asText() ?: return@forEach
            val name = p.get("propertyName")?.asText() ?: ""
            val allowCustom = p.get("allowCustomPropertyValue")?.asBoolean() ?: false
            val values = mutableSetOf<String>()
            p.get("propertyValues")?.forEach { pv ->
                (pv.get("propertyValue")?.asText() ?: pv.get("value")?.asText())?.takeIf { it.isNotBlank() }
                    ?.let { values.add(it) }
            }
            val sp = SalesProp(code, name, allowCustom, values)
            when {
                name.contains("颜色") || name.contains("色") -> color = sp
                name.contains("尺码") || name.contains("码") -> size = sp
            }
        }
        return color to size
    }

    /** 兼容 data 为数组 / data.list / data.records 等包裹 */
    private fun extractList(node: JsonNode): JsonNode {
        val data = node.get("data") ?: return node
        if (data.isArray) return data
        data.get("list")?.let { if (it.isArray) return it }
        data.get("records")?.let { if (it.isArray) return it }
        data.get("rows")?.let { if (it.isArray) return it }
        return node
    }
}
