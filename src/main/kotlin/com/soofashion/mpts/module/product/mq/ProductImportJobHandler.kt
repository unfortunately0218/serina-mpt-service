package com.soofashion.mpts.module.product.mq

import com.soofashion.mpts.common.mq.TaskJob
import com.soofashion.mpts.common.mq.TaskJobHandler
import com.soofashion.mpts.common.mq.TaskJobTypes
import com.soofashion.mpts.module.product.service.ImportTaskService
import org.springframework.stereotype.Component

/**
 * 商品资料 / 图片包导入任务处理器（MQ worker 调用）
 */
@Component
class ProductImportJobHandler(
    private val importTaskService: ImportTaskService
) : TaskJobHandler {

    override fun jobTypes(): List<String> = listOf(
        TaskJobTypes.IMPORT_PRODUCT_EXCEL,
        TaskJobTypes.IMPORT_PRODUCT_SIZE,
        TaskJobTypes.IMPORT_PRODUCT_SUPPLIER,
        TaskJobTypes.IMPORT_PRODUCT_IMAGES
    )

    override fun handle(job: TaskJob) {
        val taskId = job.taskId ?: throw IllegalArgumentException("商品导入任务缺少任务ID")
        importTaskService.executeTask(taskId)
    }
}
