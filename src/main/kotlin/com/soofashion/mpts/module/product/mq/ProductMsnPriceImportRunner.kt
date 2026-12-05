package com.soofashion.mpts.module.product.mq

import com.soofashion.mpts.common.mq.AsyncImportRunner
import com.soofashion.mpts.common.mq.AsyncImportTypes
import com.soofashion.mpts.module.product.service.ProductMsnPriceService
import org.springframework.stereotype.Component
import org.springframework.web.multipart.MultipartFile

/**
 * 商品货号含税成本 / 唯品会底价导入执行器
 *
 * 导入只落 product_msn_price（货号维度 upsert），不阻塞商品导入主流程。
 */
@Component
class ProductMsnPriceImportRunner(
    private val service: ProductMsnPriceService
) : AsyncImportRunner {

    override fun taskType(): String = AsyncImportTypes.MSN_PRICE

    override fun run(files: Map<String, MultipartFile>, operator: String, extra: Map<String, Any?>): Any {
        val file = files["file"] ?: files.values.firstOrNull() ?: error("缺少导入文件")
        return service.importExcel(file, operator)
    }
}
