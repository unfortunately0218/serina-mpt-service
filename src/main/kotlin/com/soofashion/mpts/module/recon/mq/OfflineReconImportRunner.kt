package com.soofashion.mpts.module.recon.mq

import com.soofashion.mpts.common.mq.AsyncImportRunner
import com.soofashion.mpts.common.mq.AsyncImportTypes
import com.soofashion.mpts.module.recon.service.OfflineReconImportService
import org.springframework.stereotype.Component
import org.springframework.web.multipart.MultipartFile

/**
 * 线下月度对账导入执行器（4 张表 + 账期）
 *
 * 提交时把 4 个文件分别落存储、账期放进 extra，worker 里再按字段名还原。
 */
@Component
class OfflineReconImportRunner(
    private val service: OfflineReconImportService
) : AsyncImportRunner {

    override fun taskType(): String = AsyncImportTypes.OFFLINE_RECON

    override fun run(files: Map<String, MultipartFile>, operator: String, extra: Map<String, Any?>): Any {
        val period = extra["period"]?.toString()?.trim().orEmpty()
        if (period.isBlank()) error("缺少对账账期")
        val rawFile = files["rawFile"] ?: error("请上传衣销易原始表")
        val tmallFile = files["tmallFile"] ?: error("请上传天猫导出订单明细表")
        return service.import(
            period,
            rawFile,
            tmallFile,
            files["vipFile"],
            files["manualFile"],
            operator
        )
    }
}
