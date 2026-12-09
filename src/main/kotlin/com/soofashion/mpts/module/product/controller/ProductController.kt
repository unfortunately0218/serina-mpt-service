package com.soofashion.mpts.module.product.controller

import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.util.SkipSignCheck
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.product.dto.ImageAddDTO
import com.soofashion.mpts.module.product.dto.ImageUpdateDTO
import com.soofashion.mpts.module.product.dto.ProductBatchPatchDTO
import com.soofashion.mpts.module.product.dto.ProductCreateDTO
import com.soofashion.mpts.module.product.dto.ProductExportTaskDTO
import com.soofashion.mpts.module.product.dto.ProductUpdateDTO
import com.soofashion.mpts.module.product.dto.SkuAddDTO
import com.soofashion.mpts.module.product.dto.SkuBatchAddDTO
import com.soofashion.mpts.module.product.dto.SkuUpdateDTO
import com.soofashion.mpts.module.product.entity.ProductExportTaskEntity
import com.soofashion.mpts.module.product.service.ProductExportTaskService
import com.soofashion.mpts.module.product.service.ProductImageService
import com.soofashion.mpts.module.product.service.ProductService
import com.soofashion.mpts.module.product.service.ProductShopShelfService
import com.soofashion.mpts.module.product.service.ProductSkuService
import com.soofashion.mpts.module.product.vo.ProductDetailVO
import com.soofashion.mpts.module.product.vo.ProductListVO
import com.soofashion.mpts.module.product.vo.ProductSupplierVO
import com.soofashion.mpts.module.user.security.CustomUserDetails
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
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
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * 商品管理接口（商品 + 图片 + SKU）
 *
 * 说明：
 * - 查询接口（list / {id}）标记 @SkipSignCheck 为公开访问；
 * - 管理接口（创建/更新/删除/图片/SKU）保留签名校验，调用方需携带签名头。
 */
@RestController
@RequestMapping("/api/product")
class ProductController(
    private val productService: ProductService,
    private val productImageService: ProductImageService,
    private val productSkuService: ProductSkuService,
    private val productShopShelfService: ProductShopShelfService,
    private val productExportTaskService: ProductExportTaskService
) {

    // ====================== 商品管理 ======================

    /**
     * 创建商品
     */
    @OperationLog(module = "商品管理", action = "新增商品")
    @RequiresPermission("product:list:create")
    @PostMapping
    fun create(@RequestBody request: ProductCreateDTO): ResponseResult<Long> {
        return try {
            ResponseResult.success(productService.create(sanitizeCreate(request)))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "创建商品失败")
        }
    }

    /**
     * 更新商品
     *
     * 供应商与补货字段按功能权限裁剪（null = 不修改），避免绕过页面直接改字段。
     */
    @OperationLog(module = "商品管理", action = "更新商品")
    @RequiresPermission("product:list:edit")
    @PutMapping("/{id}")
    fun update(@PathVariable id: Long, @RequestBody request: ProductUpdateDTO): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(productService.update(id, sanitizeUpdate(request)))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "更新商品失败")
        }
    }

    /**
     * 批量修改款维度补货属性（是否可补 / 货期）
     */
    @OperationLog(module = "商品管理", action = "批量修改补货属性")
    @RequiresPermission("product:list:replenish-edit")
    @PutMapping("/batch")
    fun batchPatch(@RequestBody request: ProductBatchPatchDTO): ResponseResult<Int> {
        return try {
            ResponseResult.success(productService.batchPatch(request))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "批量修改失败")
        }
    }

    /**
     * 删除商品（级联删除该款全部图片与 SKU）
     */
    @OperationLog(module = "商品管理", action = "删除商品")
    @RequiresPermission("product:list:delete")
    @DeleteMapping("/{id}")
    fun delete(@PathVariable id: Long): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(productService.delete(id))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "删除商品失败")
        }
    }

    /**
     * 批量删除商品（级联删除全部图片与 SKU）
     */
    @OperationLog(module = "商品管理", action = "批量删除商品")
    @RequiresPermission("product:list:delete")
    @DeleteMapping("/batch")
    fun batchDelete(@RequestBody ids: List<Long>): ResponseResult<Int> {
        return try {
            ResponseResult.success(productService.batchDelete(ids))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "批量删除商品失败")
        }
    }

    // ====================== 商品查询 ======================

    /**
     * 商品分页列表（每个商品附带列表图）
     */
    @SkipSignCheck
    @RequiresPermission("product:list:view")
    @GetMapping("/list")
    fun list(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) name: String? = null,
        @RequestParam(required = false) osn: List<String>? = null,
        @RequestParam(required = false) msn: List<String>? = null,
        @RequestParam(required = false) category: List<String>? = null,
        @RequestParam(required = false) brandSn: List<String>? = null,
        @RequestParam(required = false) supplier: List<String>? = null,
        @RequestParam(required = false) supplierCode: List<String>? = null,
        @RequestParam(required = false) status: Int? = null,
        @RequestParam(required = false) aikucunUploaded: Boolean? = null,
        @RequestParam(required = false) tags: List<String>? = null,
        @RequestParam(required = false) salesTier: List<String>? = null,
        @RequestParam(required = false) exclusivePlatform: List<String>? = null,
        @RequestParam(required = false) reservedPlatform: List<String>? = null,
        @RequestParam(required = false) seasons: List<String>? = null,
        @RequestParam(required = false) offlineStyle: Boolean? = null,
        @RequestParam(required = false) clearance: Boolean? = null,
        @RequestParam(required = false) replenishable: Boolean? = null,
        @RequestParam(required = false) leadTimeMin: Int? = null,
        @RequestParam(required = false) leadTimeMax: Int? = null,
        @RequestParam(required = false) moqMin: Int? = null,
        @RequestParam(required = false) moqMax: Int? = null,
        @RequestParam(required = false) sortField: String? = null,
        @RequestParam(required = false) sortOrder: String? = null
    ): ResponseResult<Page<ProductListVO>> {
        return try {
            val page = productService.page(
                pageNum, pageSize, name, osn, msn, category, brandSn, supplier, supplierCode,
                status, aikucunUploaded, tags,
                salesTier = salesTier, exclusivePlatform = exclusivePlatform, reservedPlatform = reservedPlatform,
                seasons = seasons, offlineStyle = offlineStyle, clearance = clearance,
                replenishable = replenishable,
                leadTimeMin = leadTimeMin, leadTimeMax = leadTimeMax,
                moqMin = moqMin, moqMax = moqMax,
                sortField = sortField, sortOrder = sortOrder
            )
            // 含税成本 / 唯品会底价属敏感字段：按「查看成本」「查看底价」权限分别下发
            val showCost = can("product:list:cost-view")
            val showFloor = can("product:list:floor-view")
            if (!showCost || !showFloor) {
                page.records.forEach { vo ->
                    vo.msnPrices = if (!showCost && !showFloor) {
                        emptyList()
                    } else {
                        vo.msnPrices.map {
                            it.copy(
                                costPrice = if (showCost) it.costPrice else null,
                                floorPrice = if (showFloor) it.floorPrice else null
                            )
                        }
                    }
                    // SKU 维度价格同样按权限脱敏
                    vo.skuPrices = if (!showCost && !showFloor) {
                        vo.skuPrices.map { it.copy(costPrice = null, floorPrice = null) }
                    } else {
                        vo.skuPrices.map {
                            it.copy(
                                costPrice = if (showCost) it.costPrice else null,
                                floorPrice = if (showFloor) it.floorPrice else null
                            )
                        }
                    }
                }
            }
            ResponseResult.success(page)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询商品列表失败")
        }
    }

    /**
     * 设置整款商品在前端商城的上下架状态（落库粒度仍为 SKU）
     */
    @OperationLog(module = "商品管理", action = "设置商城上架状态")
    @RequiresPermission("product:list:shelf")
    @PutMapping("/shop-shelf/{osn}")
    fun setShopShelf(
        @PathVariable osn: String,
        @RequestParam enabled: Boolean
    ): ResponseResult<Int> {
        return try {
            ResponseResult.success(productShopShelfService.setStyleShelf(osn, enabled))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "设置商城上架状态失败")
        }
    }

    /**
     * 商品三级品类选项（商品列表筛选下拉）
     */
    @RequiresPermission("product:list:view", "product:list:create", "product:list:edit")
    @GetMapping("/categories")
    fun categories(): ResponseResult<List<String>> {
        return try {
            ResponseResult.success(productService.listCategories())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询品类失败")
        }
    }

    /**
     * 商品季节选项（商品列表筛选下拉，按款号推导）
     */
    @RequiresPermission("product:list:view", "product:list:create", "product:list:edit")
    @GetMapping("/seasons")
    fun seasons(): ResponseResult<List<String>> {
        return try {
            ResponseResult.success(productService.listSeasons())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询季节失败")
        }
    }

    /**
     * 商品标签选项（商品列表筛选下拉）
     */
    @RequiresPermission("product:list:view", "product:list:create", "product:list:edit", "product:list:import")
    @GetMapping("/tags")
    fun tags(): ResponseResult<List<String>> {
        return try {
            ResponseResult.success(productService.listTags())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询商品标签失败")
        }
    }

    /**
     * 供应商选项（商品列表字母索引筛选弹窗）
     */
    @RequiresPermission("product:list:view", "product:list:create", "product:list:edit", "product:list:import")
    @GetMapping("/suppliers")
    fun suppliers(): ResponseResult<List<ProductSupplierVO>> {
        return try {
            ResponseResult.success(productService.listSuppliers())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询供应商失败")
        }
    }

    /**
     * 提交商品导出任务（Excel / 图片包 / 货盘表）：ids 非空时按勾选导出，否则按筛选条件导出
     *
     * 货盘表单独由「导出货表」权限控制，Excel / 图片包由「导出商品」控制。
     */
    @OperationLog(module = "商品管理", action = "提交商品导出任务")
    @RequiresPermission("product:list:export", "product:list:offering-export")
    @PostMapping("/export/task")
    fun submitExportTask(@RequestBody request: ProductExportTaskDTO): ResponseResult<Long> {
        return try {
            val exportType = request.exportType?.uppercase() ?: "EXCEL"
            val allowed = if (exportType == "OFFERING") {
                can("product:list:offering-export")
            } else {
                can("product:list:export")
            }
            if (!allowed) {
                return ResponseResult.error(if (exportType == "OFFERING") "无导出货表权限" else "无导出权限")
            }
            ResponseResult.success(productExportTaskService.submit(request, currentUsername()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "提交导出任务失败")
        }
    }

    /**
     * 当前用户的导出任务列表
     */
    @RequiresPermission("product:list:export", "product:list:offering-export")
    @GetMapping("/export/tasks")
    fun listExportTasks(
        @RequestParam(required = false, defaultValue = "20") limit: Int
    ): ResponseResult<List<ProductExportTaskEntity>> {
        return try {
            ResponseResult.success(productExportTaskService.listRecentTasks(currentUsername(), limit))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询导出任务失败")
        }
    }

    /**
     * 下载已完成的导出文件
     */
    @RequiresPermission("product:list:export", "product:list:offering-export")
    @GetMapping("/export/task/{id}/download")
    fun downloadExportTask(@PathVariable id: Long): ResponseEntity<StreamingResponseBody> {
        val task = productExportTaskService.getTask(id)
            ?: return ResponseEntity.notFound().build()
        if (task.createdBy != currentUsername()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build()
        }
        if (task.status != "COMPLETED") {
            return ResponseEntity.status(HttpStatus.CONFLICT).build()
        }
        val stream = productExportTaskService.openFile(task)
            ?: return ResponseEntity.status(HttpStatus.CONFLICT).build()

        val contentType = if (task.taskType == "EXCEL" || task.taskType == "OFFERING") {
            ProductExportTaskService.EXCEL_CONTENT_TYPE
        } else {
            ProductExportTaskService.ZIP_CONTENT_TYPE
        }
        val body = StreamingResponseBody { output ->
            stream.use { it.copyTo(output) }
        }
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, attachmentHeader(task.fileName))
            .header(HttpHeaders.CONTENT_LENGTH, task.fileSize.toString())
            .contentType(MediaType.parseMediaType(contentType))
            .body(body)
    }

    /**
     * 商品详情（含全部图片、SKU 及可选颜色/尺码）
     */
    @SkipSignCheck
    @RequiresPermission("product:list:view", "product:list:create", "product:list:edit")
    @GetMapping("/{id}")
    fun detail(@PathVariable id: Long): ResponseResult<ProductDetailVO> {
        return try {
            var vo = productService.getDetail(id)
                ?: throw IllegalArgumentException("商品不存在：$id")
            // SKU 含税成本 / 唯品会底价按列表同等权限脱敏，避免详情接口绕过权限
            val showCost = can("product:list:cost-view")
            val showFloor = can("product:list:floor-view")
            if (!showCost || !showFloor) {
                vo = vo.copy(
                    skus = vo.skus.map {
                        it.copy(
                            costPrice = if (showCost) it.costPrice else null,
                            floorPrice = if (showFloor) it.floorPrice else null
                        )
                    }
                )
            }
            ResponseResult.success(vo)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询商品详情失败")
        }
    }

    // ====================== 图片管理 ======================

    /**
     * 添加图片
     */
    @OperationLog(module = "商品管理", action = "添加商品图片")
    @RequiresPermission("product:list:edit")
    @PostMapping("/image")
    fun addImage(@RequestBody request: ImageAddDTO): ResponseResult<Long> {
        return try {
            ResponseResult.success(productImageService.add(request))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "添加图片失败")
        }
    }

    /**
     * 更新图片（url / 类型 / 排序）
     */
    @OperationLog(module = "商品管理", action = "更新商品图片")
    @RequiresPermission("product:list:edit")
    @PutMapping("/image/{id}")
    fun updateImage(@PathVariable id: Long, @RequestBody request: ImageUpdateDTO): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(productImageService.update(id, request))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "更新图片失败")
        }
    }

    /**
     * 删除图片
     */
    @OperationLog(module = "商品管理", action = "删除商品图片")
    @RequiresPermission("product:list:edit")
    @DeleteMapping("/image/{id}")
    fun deleteImage(@PathVariable id: Long): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(productImageService.delete(id))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "删除图片失败")
        }
    }

    // ====================== SKU 管理（规格 = 颜色 + 尺码） ======================

    /**
     * 添加单个 SKU
     */
    @OperationLog(module = "商品管理", action = "添加SKU")
    @RequiresPermission("product:list:edit")
    @PostMapping("/sku")
    fun addSku(@RequestBody request: SkuAddDTO): ResponseResult<Long> {
        return try {
            ResponseResult.success(productSkuService.addSku(sanitizeSkuAdd(request)))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "添加SKU失败")
        }
    }

    /**
     * 批量添加 SKU（一次创建多个颜色尺码组合）
     */
    @OperationLog(module = "商品管理", action = "批量添加SKU")
    @RequiresPermission("product:list:edit")
    @PostMapping("/sku/batch")
    fun batchAddSkus(@RequestBody request: SkuBatchAddDTO): ResponseResult<Int> {
        return try {
            val sanitized = request.copy(
                skus = request.skus.map { item ->
                    if (!can("product:list:price-import") || !can("product:list:replenish-edit")) {
                        item.copy(
                            costPrice = if (can("product:list:price-import")) item.costPrice else null,
                            floorPrice = if (can("product:list:price-import")) item.floorPrice else null,
                            replenishable = if (can("product:list:replenish-edit")) item.replenishable else true
                        )
                    } else item
                }
            )
            ResponseResult.success(productSkuService.batchAddSkus(sanitized))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "批量添加SKU失败")
        }
    }

    /**
     * 更新 SKU
     */
    @OperationLog(module = "商品管理", action = "更新SKU")
    @RequiresPermission("product:list:edit")
    @PutMapping("/sku/{id}")
    fun updateSku(@PathVariable id: Long, @RequestBody request: SkuUpdateDTO): ResponseResult<Boolean> {
        return try {
            val sanitized = request.copy(
                costPrice = if (can("product:list:price-import")) request.costPrice else null,
                floorPrice = if (can("product:list:price-import")) request.floorPrice else null,
                replenishable = if (can("product:list:replenish-edit")) request.replenishable else null
            )
            ResponseResult.success(productSkuService.updateSku(id, sanitized))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "更新SKU失败")
        }
    }

    /**
     * 更新 SKU 库存
     */
    @OperationLog(module = "商品管理", action = "更新SKU库存")
    @RequiresPermission("product:list:edit")
    @PutMapping("/sku/{id}/stock")
    fun updateStock(@PathVariable id: Long, @RequestParam stock: Int): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(productSkuService.updateStock(id, stock))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "更新库存失败")
        }
    }

    /**
     * 删除 SKU
     */
    @OperationLog(module = "商品管理", action = "删除SKU")
    @RequiresPermission("product:list:edit")
    @DeleteMapping("/sku/{id}")
    fun deleteSku(@PathVariable id: Long): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(productSkuService.deleteSku(id))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "删除SKU失败")
        }
    }

    // ====================== 私有工具 ======================

    /** 无「编辑供应商信息」「编辑补货信息」权限时，创建请求里的对应字段按默认值落库 */
    private fun sanitizeCreate(request: ProductCreateDTO): ProductCreateDTO = request.copy(
        supplier = if (can("product:list:supplier-edit")) request.supplier else "",
        supplierCode = if (can("product:list:supplier-edit")) request.supplierCode else "",
        replenishable = if (can("product:list:replenish-edit")) request.replenishable else true,
        leadTimeDays = if (can("product:list:replenish-edit")) request.leadTimeDays else 10,
        replenishMoq = if (can("product:list:replenish-edit")) request.replenishMoq else 0
    )

    /** 更新请求里无权限的字段置空，服务端语义为「不修改」 */
    private fun sanitizeUpdate(request: ProductUpdateDTO): ProductUpdateDTO = request.copy(
        supplier = if (can("product:list:supplier-edit")) request.supplier else null,
        supplierCode = if (can("product:list:supplier-edit")) request.supplierCode else null,
        replenishable = if (can("product:list:replenish-edit")) request.replenishable else null,
        leadTimeDays = if (can("product:list:replenish-edit")) request.leadTimeDays else null,
        replenishMoq = if (can("product:list:replenish-edit")) request.replenishMoq else null
    )

    private fun sanitizeSkuAdd(request: SkuAddDTO): SkuAddDTO = request.copy(
        costPrice = if (can("product:list:price-import")) request.costPrice else null,
        floorPrice = if (can("product:list:price-import")) request.floorPrice else null,
        replenishable = if (can("product:list:replenish-edit")) request.replenishable else true
    )

    private fun currentUsername(): String {
        val auth = SecurityContextHolder.getContext().authentication ?: return "system"
        return (auth.principal as? CustomUserDetails)?.username ?: "system"
    }

    private fun can(permissionCode: String): Boolean {
        val auth = SecurityContextHolder.getContext().authentication ?: return false
        if (auth.authorities.any { it.authority == "ROLE_ADMIN" }) return true
        return auth.authorities.any { it.authority == permissionCode }
    }

    private fun attachmentHeader(fileName: String): String {
        val encoded = URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20")
        return "attachment; filename*=UTF-8''$encoded"
    }
}
