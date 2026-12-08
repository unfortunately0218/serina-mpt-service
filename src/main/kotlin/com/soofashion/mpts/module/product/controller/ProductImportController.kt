package com.soofashion.mpts.module.product.controller

import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.mq.AsyncImportSubmitService
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.product.dto.ProductImportOptions
import com.soofashion.mpts.module.product.dto.ProductPriceTemplateFile
import com.soofashion.mpts.module.product.entity.ImportTaskEntity
import com.soofashion.mpts.module.product.service.ImportTaskService
import com.soofashion.mpts.module.product.service.ProductImportService
import com.soofashion.mpts.module.product.service.ProductSupplierImportService
import com.soofashion.mpts.module.product.support.InMemoryMultipartFile
import com.soofashion.mpts.module.user.security.CustomUserDetails
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.*
import org.springframework.web.multipart.MultipartFile
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

@RestController
@RequestMapping("/api/product/import")
class ProductImportController(
    private val importTaskService: ImportTaskService,
    private val productService: com.soofashion.mpts.module.product.service.ProductService,
    private val productImportService: ProductImportService,
    private val productSupplierImportService: ProductSupplierImportService,
    private val asyncImportSubmitService: AsyncImportSubmitService
) {

    /** 下载商品 Excel 导入模板（含供应商、补货、成本底价与唯品会字段）；includeFiltered 时连带当前筛选商品预填数据 */
    @RequiresPermission("product:list:import")
    @GetMapping("/excel/template")
    fun excelTemplate(
        @RequestParam(required = false, defaultValue = "false") includeFiltered: Boolean,
        @RequestParam(required = false) name: String?,
        @RequestParam(required = false) osn: List<String>?,
        @RequestParam(required = false) msn: List<String>?,
        @RequestParam(required = false) category: List<String>?,
        @RequestParam(required = false) brandSn: List<String>?,
        @RequestParam(required = false) supplier: List<String>?,
        @RequestParam(required = false) supplierCode: List<String>?,
        @RequestParam(required = false) status: Int?
    ): ResponseEntity<*> =
        templateResponse {
            val products = if (includeFiltered) {
                productService.listForExport(
                    ids = null,
                    name = name,
                    osn = osn,
                    msn = msn,
                    category = category,
                    brandSn = brandSn,
                    supplier = supplier,
                    supplierCode = supplierCode,
                    status = status
                )
            } else {
                emptyList()
            }
            productImportService.buildImportTemplate(products, importOptions())
        }

    /** 下载供应商信息导入模板（款号、供应商、供应商编码） */
    @RequiresPermission("product:list:supplier-edit")
    @GetMapping("/supplier/template")
    fun supplierTemplate(): ResponseEntity<*> =
        templateResponse { productSupplierImportService.buildTemplate() }

    private fun templateResponse(builder: () -> ProductPriceTemplateFile): ResponseEntity<*> {
        return try {
            val file = builder()
            val encoded = URLEncoder.encode(file.fileName, StandardCharsets.UTF_8).replace("+", "%20")
            ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''$encoded")
                .contentType(
                    MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                    )
                )
                .body(file.content)
        } catch (e: Exception) {
            ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ResponseResult.error<Any>(e.message ?: "生成导入模板失败"))
        }
    }

    @OperationLog(module = "商品管理", action = "商品资料导入")
    @RequiresPermission("product:list:import")
    @PostMapping("/excel")
    fun importExcel(@RequestParam("file") file: MultipartFile): ResponseResult<Long> {
        return try {
            val key = asyncImportSubmitService.storeFile("EXCEL", file)
            ResponseResult.success(
                importTaskService.submitExcel(
                    key,
                    file.originalFilename ?: fileNameOf(key),
                    currentUsername(),
                    importOptions()
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "商品资料导入失败")
        }
    }

    @OperationLog(module = "商品管理", action = "常态商品尺码信息导入")
    @RequiresPermission("product:list:import")
    @PostMapping("/size")
    fun importSize(@RequestParam("file") file: MultipartFile): ResponseResult<Long> {
        return try {
            val key = asyncImportSubmitService.storeFile("SIZE", file)
            ResponseResult.success(
                importTaskService.submitSize(key, file.originalFilename ?: fileNameOf(key), currentUsername())
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "常态商品尺码信息导入失败")
        }
    }

    @OperationLog(module = "商品管理", action = "商品供应商信息导入")
    @RequiresPermission("product:list:supplier-edit")
    @PostMapping("/supplier")
    fun importSupplier(@RequestParam("file") file: MultipartFile): ResponseResult<Long> {
        return try {
            val key = asyncImportSubmitService.storeFile("SUPPLIER", file)
            ResponseResult.success(
                importTaskService.submitSupplier(key, file.originalFilename ?: fileNameOf(key), currentUsername())
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "商品供应商信息导入失败")
        }
    }

    @OperationLog(module = "商品管理", action = "商品图片导入")
    @RequiresPermission("product:list:import")
    @PostMapping("/images")
    fun importImages(@RequestParam("file") file: MultipartFile): ResponseResult<Long> {
        return try {
            val key = asyncImportSubmitService.storeFile("IMAGES", file)
            ResponseResult.success(
                importTaskService.submitImages(key, file.originalFilename ?: fileNameOf(key), currentUsername())
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "商品图片导入失败")
        }
    }

    @OperationLog(module = "商品管理", action = "商品资料导入")
    @RequiresPermission("product:list:import")
    @PostMapping("/excel/key")
    fun importExcelByKey(@RequestParam("key") key: String): ResponseResult<Long> {
        return try {
            ResponseResult.success(
                importTaskService.submitExcel(key, fileNameOf(key), currentUsername(), importOptions())
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "商品资料导入失败")
        }
    }

    @OperationLog(module = "商品管理", action = "商品图片导入")
    @RequiresPermission("product:list:import")
    @PostMapping("/images/key")
    fun importImagesByKey(@RequestParam("key") key: String): ResponseResult<Long> {
        return try {
            ResponseResult.success(
                importTaskService.submitImages(key, fileNameOf(key), currentUsername())
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "商品图片导入失败")
        }
    }

    private fun fileNameOf(key: String): String = InMemoryMultipartFile.fileNameOf(key)

    @OperationLog(module = "商品管理", action = "提交商品资料导入任务")
    @RequiresPermission("product:list:import")
    @PostMapping("/excel/task")
    fun submitExcelTask(
        @RequestParam("key") key: String,
        @RequestParam("fileName", required = false, defaultValue = "") fileName: String
    ): ResponseResult<Long> {
        return try {
            val operator = currentUsername()
            val name = fileName.ifBlank { InMemoryMultipartFile.fileNameOf(key) }
            ResponseResult.success(importTaskService.submitExcel(key, name, operator, importOptions()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "提交导入任务失败")
        }
    }

    @OperationLog(module = "商品管理", action = "提交商品图片导入任务")
    @RequiresPermission("product:list:import")
    @PostMapping("/images/task")
    fun submitImagesTask(
        @RequestParam("key") key: String,
        @RequestParam("fileName", required = false, defaultValue = "") fileName: String
    ): ResponseResult<Long> {
        return try {
            val operator = currentUsername()
            val name = fileName.ifBlank { InMemoryMultipartFile.fileNameOf(key) }
            ResponseResult.success(importTaskService.submitImages(key, name, operator))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "提交导入任务失败")
        }
    }

    @OperationLog(module = "商品管理", action = "提交常态商品尺码信息导入任务")
    @RequiresPermission("product:list:import")
    @PostMapping("/size/task")
    fun submitSizeTask(
        @RequestParam("key") key: String,
        @RequestParam("fileName", required = false, defaultValue = "") fileName: String
    ): ResponseResult<Long> {
        return try {
            val operator = currentUsername()
            val name = fileName.ifBlank { InMemoryMultipartFile.fileNameOf(key) }
            ResponseResult.success(importTaskService.submitSize(key, name, operator))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "提交导入任务失败")
        }
    }

    @OperationLog(module = "商品管理", action = "提交商品供应商信息导入任务")
    @RequiresPermission("product:list:supplier-edit")
    @PostMapping("/supplier/task")
    fun submitSupplierTask(
        @RequestParam("key") key: String,
        @RequestParam("fileName", required = false, defaultValue = "") fileName: String
    ): ResponseResult<Long> {
        return try {
            val operator = currentUsername()
            val name = fileName.ifBlank { InMemoryMultipartFile.fileNameOf(key) }
            ResponseResult.success(importTaskService.submitSupplier(key, name, operator))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "提交导入任务失败")
        }
    }

    @RequiresPermission("product:list:import", "product:list:supplier-edit")
    @GetMapping("/task/{id}")
    fun getTask(@PathVariable id: Long): ResponseResult<ImportTaskEntity> {
        return try {
            val task = importTaskService.getTask(id)
                ?: return ResponseResult.error("任务不存在：$id")
            ResponseResult.success(task)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询任务失败")
        }
    }

    @RequiresPermission("product:list:import", "product:list:supplier-edit")
    @GetMapping("/tasks")
    fun listTasks(@RequestParam(required = false, defaultValue = "20") limit: Int): ResponseResult<List<ImportTaskEntity>> {
        return try {
            ResponseResult.success(importTaskService.listRecentTasks(currentUsername(), limit))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询任务列表失败")
        }
    }

    private fun currentUsername(): String {
        val auth = SecurityContextHolder.getContext().authentication ?: return "system"
        return (auth.principal as? CustomUserDetails)?.username ?: "system"
    }

    /** 提交时的功能权限快照：异步执行阶段已无登录上下文 */
    private fun importOptions() = ProductImportOptions(
        canEditPrice = can("product:list:price-import"),
        canEditSupplier = can("product:list:supplier-edit"),
        canEditReplenish = can("product:list:replenish-edit")
    )

    private fun can(permissionCode: String): Boolean {
        val auth = SecurityContextHolder.getContext().authentication ?: return false
        if (auth.authorities.any { it.authority == "ROLE_ADMIN" }) return true
        return auth.authorities.any { it.authority == permissionCode }
    }
}
