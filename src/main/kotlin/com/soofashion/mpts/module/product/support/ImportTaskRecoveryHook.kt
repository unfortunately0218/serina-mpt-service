package com.soofashion.mpts.module.product.support

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.soofashion.mpts.common.mq.TaskQueueStartupHook
import com.soofashion.mpts.module.product.dao.ImportTaskMapper
import com.soofashion.mpts.module.product.entity.ImportTaskEntity
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * 队列 worker 启动前清理上一次进程退出时遗留的「执行中」导入任务。
 *
 * 导入任务都在独立事务/批次里写入，进程中途退出时状态会停留在 PROCESSING，
 * 这里统一标记为失败并提示重新提交，避免前端一直转圈。
 */
@Component
class ImportTaskRecoveryHook(
    private val importTaskMapper: ImportTaskMapper
) : TaskQueueStartupHook {

    private val log = LoggerFactory.getLogger(ImportTaskRecoveryHook::class.java)

    override fun onBeforeWorkerStart() {
        val affected = importTaskMapper.update(
            null,
            UpdateWrapper<ImportTaskEntity>()
                .eq("status", "PROCESSING")
                .set("status", "FAILED")
                .set("error_message", "服务重启导致任务中断，请重新提交导入")
        )
        if (affected > 0) {
            log.warn("检测到 {} 个上次未完成的导入任务，已标记为失败，请重新提交", affected)
        }
    }
}
