package com.soofashion.mpts.module.aikucun.controller

import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.aikucun.config.AikucunConfigInitializer
import com.soofashion.mpts.module.aikucun.client.AikucunApiException
import com.soofashion.mpts.module.aikucun.config.AikucunConfigStore
import com.soofashion.mpts.module.aikucun.dto.BatchPublishRequest
import com.soofashion.mpts.module.aikucun.dto.ForbiddenBatchInput
import com.soofashion.mpts.module.aikucun.dto.ForbiddenWordInput
import com.soofashion.mpts.module.aikucun.dto.PublishRequest
import com.soofashion.mpts.module.aikucun.service.AikucunAuthService
import com.soofashion.mpts.module.aikucun.service.AikucunBizException
import com.soofashion.mpts.module.aikucun.service.AikucunCatalogService
import com.soofashion.mpts.module.aikucun.service.AikucunForbiddenWordService
import com.soofashion.mpts.module.aikucun.service.AikucunProductPushService
import com.soofashion.mpts.module.system.service.SysConfigService
import com.soofashion.mpts.module.user.security.CustomUserDetails
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * 爱库存开放平台管理端接口。配置读取需要 system:config:view，配置写入需要 system:config:write；
 * 商品发布使用 product:list:publish。业务校验失败返回友好错误而非裸异常。
 */
@RestController
@RequestMapping("/api/admin/aikucun")
class AdminAikucunController(
    private val sysConfigService: SysConfigService,
    private val cfg: AikucunConfigStore,
    private val authService: AikucunAuthService,
    private val catalogService: AikucunCatalogService,
    private val pushService: AikucunProductPushService,
    private val forbiddenWordService: AikucunForbiddenWordService
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // ====================== 配置 ======================

    @RequiresPermission("system:config:view")
    @GetMapping("/config")
    fun getConfig(): ResponseResult<Map<String, String>> {
        val result = LinkedHashMap<String, String>()
        AikucunConfigInitializer.DEFAULTS.keys.forEach { key ->
            val v = sysConfigService.getValue(key)
            result[key] = if (key in AikucunConfigInitializer.SENSITIVE) mask(v) else v
        }
        return ResponseResult.success(result)
    }

    @OperationLog(module = "爱库存", action = "更新爱库存配置")
    @RequiresPermission("system:config:write")
    @PutMapping("/config")
    fun putConfig(@RequestBody body: Map<String, String>): ResponseResult<Boolean> {
        body.forEach { (key, value) ->
            if (key !in AikucunConfigInitializer.DEFAULTS) return ResponseResult.error("非法配置项: $key")
            val v = value.trim()
            if (key in AikucunConfigInitializer.SENSITIVE && v.contains("****")) {
                return ResponseResult.build(HttpStatus.BAD_REQUEST, msg = "敏感配置不允许提交掩码值: $key")
            }
            sysConfigService.setValue(key, v)
            sysConfigService.refreshCache(key)
        }
        return ResponseResult.success(true)
    }

    // ====================== 违禁词 ======================

    @RequiresPermission("system:config:view")
    @GetMapping("/forbidden-words")
    fun forbiddenWords(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) keyword: String?
    ): ResponseResult<Any> = wrapBiz {
        val page = forbiddenWordService.page(keyword, pageNum, pageSize)
        mapOf("total" to page.total, "records" to page.records)
    }

    @OperationLog(module = "爱库存", action = "新增违禁词")
    @RequiresPermission("system:config:write")
    @PostMapping("/forbidden-words")
    fun createForbiddenWord(@RequestBody body: ForbiddenWordInput): ResponseResult<Any> = wrapBiz {
        forbiddenWordService.create(body)
    }

    @OperationLog(module = "爱库存", action = "修改违禁词")
    @RequiresPermission("system:config:write")
    @PutMapping("/forbidden-words/{id}")
    fun updateForbiddenWord(
        @PathVariable id: Long,
        @RequestBody body: ForbiddenWordInput
    ): ResponseResult<Any> = wrapBiz {
        forbiddenWordService.update(id, body)
    }

    @OperationLog(module = "爱库存", action = "删除违禁词")
    @RequiresPermission("system:config:write")
    @DeleteMapping("/forbidden-words/{id}")
    fun deleteForbiddenWord(@PathVariable id: Long): ResponseResult<Any> = wrapBiz {
        forbiddenWordService.delete(id)
    }

    @OperationLog(module = "爱库存", action = "批量新增违禁词")
    @RequiresPermission("system:config:write")
    @PostMapping("/forbidden-words/batch")
    fun batchCreateForbiddenWords(@RequestBody body: ForbiddenBatchInput): ResponseResult<Any> = wrapBiz {
        forbiddenWordService.batchCreate(body)
    }

    // ====================== 连通 / 类目 ======================

    @OperationLog(module = "爱库存", action = "爱库存连通测试")
    @RequiresPermission("system:config:view")
    @PostMapping("/connection-test")
    fun connectionTest(): ResponseResult<Map<String, Any?>> {
        return try {
            if (!cfg.enabled() || cfg.appId().isBlank() || cfg.appSecret().isBlank()) {
                return ResponseResult.success(
                    mapOf("ok" to false, "message" to "请先在系统配置「爱库存」中填写 AppID/AppSecret 并保存开启")
                )
            }
            val brands = catalogService.listBrands()
            ResponseResult.success(mapOf("ok" to true, "message" to "连通并签名验证通过", "data" to brands))
        } catch (e: AikucunBizException) {
            ResponseResult.success(mapOf("ok" to false, "message" to e.message))
        } catch (e: Exception) {
            log.warn("aikucun connection-test 失败: {}", e.message)
            ResponseResult.success(mapOf("ok" to false, "message" to (e.message ?: "连通失败")))
        }
    }

    @RequiresPermission("system:config:view")
    @GetMapping("/catalog")
    fun catalog(
        @RequestParam type: String,
        @RequestParam(required = false) categoryCode: String?
    ): ResponseResult<Any> {
        return try {
            if (!cfg.enabled() || cfg.appId().isBlank() || cfg.appSecret().isBlank()) {
                return ResponseResult.build(
                    HttpStatus.BAD_REQUEST,
                    msg = "请先在系统配置「爱库存」中填写 AppID/AppSecret 并保存开启"
                )
            }
            val data = when (type) {
                "brands" -> catalogService.listBrands()
                "categories" -> catalogService.listCategories()
                "descendant" -> {
                    if (categoryCode.isNullOrBlank()) {
                        return ResponseResult.build(HttpStatus.BAD_REQUEST, msg = "查询子类目需传 categoryCode（二级类目）")
                    }
                    catalogService.listDescendantCategories(categoryCode)
                }
                "productTypes" -> {
                    if (categoryCode.isNullOrBlank()) {
                        return ResponseResult.build(HttpStatus.BAD_REQUEST, msg = "查询商品类型需传 categoryCode（三级类目）")
                    }
                    catalogService.listProductTypes(categoryCode)
                }
                "properties" -> {
                    if (categoryCode.isNullOrBlank()) {
                        return ResponseResult.build(HttpStatus.BAD_REQUEST, msg = "查询类目属性需传 categoryCode（三级类目）")
                    }
                    catalogService.listProperties(categoryCode)
                }
                else -> return ResponseResult.build(HttpStatus.BAD_REQUEST, msg = "未知 type: $type（brands|categories|descendant|productTypes|properties）")
            }
            ResponseResult.success(data)
        } catch (e: AikucunBizException) {
            ResponseResult.build(HttpStatus.BAD_REQUEST, msg = e.message)
        } catch (e: Exception) {
            ResponseResult.build(HttpStatus.BAD_REQUEST, msg = e.message ?: "拉取失败")
        }
    }

    @OperationLog(module = "爱库存", action = "换取爱库存Token", logParams = false)
    @RequiresPermission("system:config:write")
    @PostMapping("/auth/token")
    fun authToken(@RequestParam code: String): ResponseResult<Any> {
        return try {
            ResponseResult.success(authService.tokenByCode(code))
        } catch (e: AikucunBizException) {
            ResponseResult.build(HttpStatus.BAD_REQUEST, msg = e.message)
        } catch (e: Exception) {
            ResponseResult.build(HttpStatus.BAD_REQUEST, msg = e.message ?: "换取 token 失败")
        }
    }

    // ====================== 商品发布 ======================

    @RequiresPermission("product:list:publish")
    @PostMapping("/product/upload-plan")
    fun uploadPlan(@RequestBody body: PublishRequest): ResponseResult<Any> = wrapBiz {
        pushService.uploadPlan(body.productId, body.overrides)
    }

    @RequiresPermission("product:list:publish")
    @PostMapping("/product/preflight")
    fun preflight(@RequestBody body: PublishRequest): ResponseResult<Any> = wrapBiz {
        pushService.preflight(body.productId, body.overrides, currentUsername())
    }

    @OperationLog(module = "爱库存", action = "发布商品到爱库存")
    @RequiresPermission("product:list:publish")
    @PostMapping("/product/publish")
    fun publish(@RequestBody body: PublishRequest): ResponseResult<Any> = wrapBiz {
        pushService.publish(body.productId, body.overrides, currentUsername())
    }

    @OperationLog(module = "爱库存", action = "批量发布商品到爱库存")
    @RequiresPermission("product:list:publish")
    @PostMapping("/product/publish-batch")
    fun publishBatch(@RequestBody body: BatchPublishRequest): ResponseResult<Any> = wrapBiz {
        body.productIds.map { pid ->
            runCatching { pushService.publish(pid, body.overrides, currentUsername()) }
                .getOrElse {
                    com.soofashion.mpts.module.aikucun.dto.PublishResult(
                        success = false, productId = pid, osn = "",
                        status = "FAILED", env = cfg.env(), message = it.message
                    )
                }
        }
    }

    @OperationLog(module = "爱库存", action = "重试商品发布")
    @RequiresPermission("product:list:publish")
    @PostMapping("/product/retry/{recordId}")
    fun retry(@PathVariable recordId: Long): ResponseResult<Any> = wrapBiz {
        pushService.retry(recordId, currentUsername())
    }

    @RequiresPermission("product:list:publish")
    @GetMapping("/product/status/{productId}")
    fun status(@PathVariable productId: Long): ResponseResult<Any> {
        val rec = pushService.latestByProductId(productId)
            ?: return ResponseResult.success(null)
        return ResponseResult.success(
            mapOf(
                "recordId" to rec.id,
                "status" to rec.status,
                "itemCode" to rec.itemCode,
                "env" to rec.channelEnv,
                "createTime" to rec.createTime?.toString(),
                "message" to rec.errorMessage
            )
        )
    }

    @RequiresPermission("product:list:publish")
    @GetMapping("/product/records")
    fun records(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) productId: Long?,
        @RequestParam(required = false) osn: String?,
        @RequestParam(required = false) status: String?
    ): ResponseResult<Any> {
        val page = pushService.pageRecords(pageNum, pageSize, productId, osn, status)
        return ResponseResult.success(mapOf("total" to page.total, "records" to page.records))
    }

    @RequiresPermission("product:list:publish")
    @GetMapping("/product/records/{id}")
    fun recordDetail(@PathVariable id: Long): ResponseResult<Any> {
        val rec = pushService.getRecord(id) ?: return ResponseResult.build(HttpStatus.NOT_FOUND, msg = "记录不存在")
        return ResponseResult.success(rec)
    }

    // ====================== 私有 ======================

    /** 统一把业务异常转成友好 400，平台异常转成带 message 的结果 */
    private fun wrapBiz(block: () -> Any): ResponseResult<Any> {
        return try {
            ResponseResult.success(block())
        } catch (e: AikucunBizException) {
            ResponseResult.build(HttpStatus.BAD_REQUEST, msg = e.message)
        } catch (e: AikucunApiException) {
            ResponseResult.build(HttpStatus.BAD_REQUEST, msg = e.message)
        } catch (e: Exception) {
            log.warn("aikucun 发布处理失败: {}", e.message)
            ResponseResult.build(HttpStatus.BAD_REQUEST, msg = e.message ?: "处理失败")
        }
    }

    private fun mask(v: String): String {
        if (v.isBlank()) return ""
        if (v.length <= 8) return "****"
        return v.take(6) + "****" + v.takeLast(4)
    }

    private fun currentUsername(): String {
        val auth = SecurityContextHolder.getContext().authentication ?: return "system"
        return (auth.principal as? CustomUserDetails)?.username ?: "system"
    }
}
