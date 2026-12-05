package com.soofashion.mpts.common.mq

/**
 * 队列任务消息体
 *
 * 采用「数据库为事实源 + Redis 队列只传递 id」的形式：
 * 任务详情（文件、状态、结果）都在业务表里，消息只负责触发执行，
 * 即使消息重复/丢失，也可以根据任务状态判断是否需要重投。
 */
data class TaskJob(
    /** 任务类型，见 [TaskJobTypes] */
    val jobType: String = "",

    /** 关联的任务ID（导入任务为 import_task.id） */
    val taskId: Long? = null,

    /** 附加参数（JSON 字符串，如 {"batchNo":"..."}） */
    val payload: String = "",

    /** 已重试次数 */
    val attempt: Int = 0,

    /** 入队时间戳（毫秒） */
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * 任务类型常量：IMPORT_* 为导入任务，POST_* 为导入后的异步后置任务
 */
object TaskJobTypes {
    /** 商品资料 Excel 导入 */
    const val IMPORT_PRODUCT_EXCEL = "IMPORT_PRODUCT_EXCEL"

    /** 常态商品尺码信息导入 */
    const val IMPORT_PRODUCT_SIZE = "IMPORT_PRODUCT_SIZE"

    /** 商品供应商信息导入 */
    const val IMPORT_PRODUCT_SUPPLIER = "IMPORT_PRODUCT_SUPPLIER"

    /** 商品图片 Zip 导入 */
    const val IMPORT_PRODUCT_IMAGES = "IMPORT_PRODUCT_IMAGES"

    /** 唯品会货号销售明细导入 */
    const val IMPORT_COMPASS_SALES = "IMPORT_COMPASS_SALES"

    /** 箱及仓位库存导入 */
    const val IMPORT_BOX_STOCK = "IMPORT_BOX_STOCK"

    /** 云仓库存导入 */
    const val IMPORT_CLOUD_STOCK = "IMPORT_CLOUD_STOCK"

    /** 罗盘汇总表重建 */
    const val POST_COMPASS_SUMMARY_REBUILD = "POST_COMPASS_SUMMARY_REBUILD"

    /** 罗盘监控批次重算 */
    const val POST_COMPASS_MONITOR_RECALC = "POST_COMPASS_MONITOR_RECALC"

    /** 罗盘货号列表图回填（商品列表图补全） */
    const val POST_COMPASS_IMAGE_BACKFILL = "POST_COMPASS_IMAGE_BACKFILL"

    /** 库存可用性缓存刷新 */
    const val POST_STOCK_AVAILABILITY_REFRESH = "POST_STOCK_AVAILABILITY_REFRESH"
}
