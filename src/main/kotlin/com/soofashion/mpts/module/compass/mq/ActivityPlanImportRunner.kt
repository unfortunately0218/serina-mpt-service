package com.soofashion.mpts.module.compass.mq

import com.soofashion.mpts.common.mq.AsyncImportRunner
import com.soofashion.mpts.common.mq.AsyncImportTypes
import com.soofashion.mpts.module.compass.service.VipActivityPlanService
import org.springframework.stereotype.Component
import org.springframework.web.multipart.MultipartFile

/** 唯品会活动计划导入执行器 */
@Component
class ActivityPlanImportRunner(
    private val service: VipActivityPlanService
) : AsyncImportRunner {

    override fun taskType(): String = AsyncImportTypes.ACTIVITY_PLAN

    override fun run(files: Map<String, MultipartFile>, operator: String, extra: Map<String, Any?>): Any =
        service.importExcel(files["file"] ?: files.values.firstOrNull() ?: error("缺少导入文件"))
}
