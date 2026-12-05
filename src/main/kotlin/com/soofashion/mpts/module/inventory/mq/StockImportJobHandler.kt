package com.soofashion.mpts.module.inventory.mq

import com.soofashion.mpts.common.mq.TaskJob
import com.soofashion.mpts.common.mq.TaskJobHandler
import com.soofashion.mpts.common.mq.TaskJobTypes
import com.soofashion.mpts.module.inventory.service.BoxStockImportTaskService
import com.soofashion.mpts.module.inventory.service.CloudStockImportTaskService
import com.soofashion.mpts.module.inventory.service.StockAvailabilityService
import org.springframework.stereotype.Component

/**
 * 库存导入任务处理器 + 库存缓存刷新后置任务（MQ worker 调用）
 */
@Component
class StockImportJobHandler(
    private val boxStockImportTaskService: BoxStockImportTaskService,
    private val cloudStockImportTaskService: CloudStockImportTaskService,
    private val stockAvailabilityService: StockAvailabilityService
) : TaskJobHandler {

    override fun jobTypes(): List<String> = listOf(
        TaskJobTypes.IMPORT_BOX_STOCK,
        TaskJobTypes.IMPORT_CLOUD_STOCK,
        TaskJobTypes.POST_STOCK_AVAILABILITY_REFRESH
    )

    override fun handle(job: TaskJob) {
        when (job.jobType) {
            TaskJobTypes.IMPORT_BOX_STOCK -> {
                val taskId = job.taskId ?: throw IllegalArgumentException("箱及仓位库存导入任务缺少任务ID")
                boxStockImportTaskService.executeTask(taskId)
            }

            TaskJobTypes.IMPORT_CLOUD_STOCK -> {
                val taskId = job.taskId ?: throw IllegalArgumentException("云仓库存导入任务缺少任务ID")
                cloudStockImportTaskService.executeTask(taskId)
            }

            TaskJobTypes.POST_STOCK_AVAILABILITY_REFRESH -> stockAvailabilityService.invalidate()
        }
    }
}
