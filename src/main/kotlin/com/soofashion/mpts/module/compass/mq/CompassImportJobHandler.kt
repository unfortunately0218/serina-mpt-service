package com.soofashion.mpts.module.compass.mq

import com.soofashion.mpts.common.mq.TaskJob
import com.soofashion.mpts.common.mq.TaskJobHandler
import com.soofashion.mpts.common.mq.TaskJobTypes
import com.soofashion.mpts.module.compass.service.CompassImageBackfillService
import com.soofashion.mpts.module.compass.service.CompassImportTaskService
import com.soofashion.mpts.module.compass.service.CompassMonitorService
import com.soofashion.mpts.module.compass.service.CompassSummaryService
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper

/**
 * 罗盘相关任务处理器（MQ worker 调用）：
 * - 销售明细导入
 * - 导入后置任务：汇总表重建、监控批次重算、货号列表图回填
 *
 * 后置任务各自独立成消息，任一失败不影响其它任务，也不会拖慢导入本身。
 */
@Component
class CompassImportJobHandler(
    private val compassImportTaskService: CompassImportTaskService,
    private val compassSummaryService: CompassSummaryService,
    private val compassMonitorService: CompassMonitorService,
    private val compassImageBackfillService: CompassImageBackfillService,
    private val objectMapper: ObjectMapper
) : TaskJobHandler {

    private val log = LoggerFactory.getLogger(CompassImportJobHandler::class.java)

    override fun jobTypes(): List<String> = listOf(
        TaskJobTypes.IMPORT_COMPASS_SALES,
        TaskJobTypes.POST_COMPASS_SUMMARY_REBUILD,
        TaskJobTypes.POST_COMPASS_MONITOR_RECALC,
        TaskJobTypes.POST_COMPASS_IMAGE_BACKFILL
    )

    override fun handle(job: TaskJob) {
        when (job.jobType) {
            TaskJobTypes.IMPORT_COMPASS_SALES -> {
                val taskId = job.taskId ?: throw IllegalArgumentException("罗盘导入任务缺少任务ID")
                compassImportTaskService.executeTask(taskId)
            }

            TaskJobTypes.POST_COMPASS_SUMMARY_REBUILD -> compassSummaryService.rebuild()

            TaskJobTypes.POST_COMPASS_MONITOR_RECALC -> {
                // 监控重算失败只影响监控页，不能让后置任务反复重试拖住队列
                runCatching { compassMonitorService.recalculateActiveBatches() }
                    .onFailure { log.warn("罗盘导入后置任务：监控批次重算失败", it) }
            }

            TaskJobTypes.POST_COMPASS_IMAGE_BACKFILL -> {
                val batchNo = payloadField(job.payload, "batchNo")
                if (batchNo.isNullOrBlank()) {
                    log.warn("列表图回填任务缺少批次号，已跳过")
                    return
                }
                val created = compassImageBackfillService.backfill(batchNo)
                log.info("罗盘导入后置任务：批次 {} 回填商品列表图 {} 张", batchNo, created)
            }
        }
    }

    private fun payloadField(payload: String?, field: String): String? {
        if (payload.isNullOrBlank()) return null
        return runCatching {
            objectMapper.readValue(payload, Map::class.java)[field]?.toString()
        }.getOrNull()
    }
}
