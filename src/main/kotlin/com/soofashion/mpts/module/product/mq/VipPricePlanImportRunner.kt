package com.soofashion.mpts.module.product.mq

import com.soofashion.mpts.common.mq.AsyncImportRunner
import com.soofashion.mpts.common.mq.AsyncImportTypes
import com.soofashion.mpts.module.product.service.VipPricePlanService
import org.springframework.stereotype.Component
import org.springframework.web.multipart.MultipartFile

/**
 * 唯品会价格体系导入执行器（货号 + 各等级价格）
 */
@Component
class VipPricePlanImportRunner(
    private val service: VipPricePlanService
) : AsyncImportRunner {

    override fun taskType(): String = AsyncImportTypes.VIP_PRICE_PLAN

    override fun run(files: Map<String, MultipartFile>, operator: String, extra: Map<String, Any?>): Any {
        val file = files["file"] ?: files.values.firstOrNull() ?: error("缺少导入文件")
        return service.importPrices(file, operator)
    }
}
