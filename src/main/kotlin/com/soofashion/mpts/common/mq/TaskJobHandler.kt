package com.soofashion.mpts.common.mq

/** 队列任务处理器：按 [TaskJobTypes] 分发执行 */
interface TaskJobHandler {

    /** 该处理器负责的任务类型 */
    fun jobTypes(): List<String>

    /** 执行任务，异常由 worker 统一重试/死信处理 */
    fun handle(job: TaskJob)
}

/**
 * worker 启动前钩子：用于处理上次进程退出遗留的执行中任务
 * （例如把长时间停留在 PROCESSING 的导入任务标记为失败）。
 */
interface TaskQueueStartupHook {
    fun onBeforeWorkerStart()
}
