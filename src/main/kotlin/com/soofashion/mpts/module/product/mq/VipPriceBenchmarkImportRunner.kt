package com.soofashion.mpts.module.product.mq

import com.soofashion.mpts.common.mq.AsyncImportRunner
import com.soofashion.mpts.common.mq.AsyncImportTypes
import com.soofashion.mpts.module.product.service.VipPriceBenchmarkService
import org.springframework.stereotype.Component
import org.springframework.web.multipart.MultipartFile

/**
 * 唯品会平台对标价导入执行器（货号维度，导入时由用户指定该文件对应的价格等级）
 */
@Component
class VipPriceBenchmarkImportRunner(
    private val service: VipPriceBenchmarkService
) : AsyncImportRunner {

    override fun taskType(): String = AsyncImportTypes.VIP_PRICE_BENCHMARK

    override fun run(files: Map<String, MultipartFile>, operator: String, extra: Map<String, Any?>): Any {
        val file = files["file"] ?: files.values.firstOrNull() ?: error("缺少导入文件")
        val level = (extra["level"] as? Number)?.toInt() ?: (extra["level"] as? String)?.toIntOrNull()
        require(level != null) { "缺少价格等级" }
        return service.importExcel(file, level, operator)
    }
}
