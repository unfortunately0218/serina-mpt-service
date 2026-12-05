package com.soofashion.mpts.common.mq

import org.springframework.web.multipart.MultipartFile

/**
 * 通用异步导入执行器
 *
 * 把原本「HTTP 线程里同步解析」的导入（电商日报、店铺目标、站外销售、对账、活动计划等）
 * 统一改成：接口只落库 + 入队，worker 线程按 [taskType] 找到对应执行器再解析。
 */
interface AsyncImportRunner {

    /** 任务类型（写入 import_task.task_type，同时决定队列 jobType = IMPORT_<taskType>） */
    fun taskType(): String

    /**
     * 执行导入
     *
     * @param files  form 字段名 -> 文件（单文件导入取 "file"）
     * @param operator 提交人（用户名）
     * @param extra 提交时附加参数（如对账账期 period、用户ID等）
     * @return 导入结果对象（序列化后写入 import_task.result_json）
     */
    fun run(files: Map<String, MultipartFile>, operator: String, extra: Map<String, Any?>): Any
}

/** 通用导入的任务类型常量 */
object AsyncImportTypes {
    const val TMALL_DAILY = "TMALL_DAILY"
    const val PDD_DAILY = "PDD_DAILY"
    const val SHOP_DAILY = "SHOP_DAILY"
    const val SHOP_TARGET = "SHOP_TARGET"
    const val SHOP_YEAR_TARGET = "SHOP_YEAR_TARGET"
    const val VIP_EXTERNAL_SALES = "VIP_EXTERNAL_SALES"
    const val OFFLINE_RECON = "OFFLINE_RECON"
    const val ACTIVITY_PLAN = "ACTIVITY_PLAN"

    /** 商品货号含税成本 / 唯品会底价 */
    const val MSN_PRICE = "MSN_PRICE"

    /** 唯品会平台对标价（价格体系） */
    const val VIP_PRICE_BENCHMARK = "VIP_PRICE_BENCHMARK"
    const val VIP_PRICE_PLAN = "VIP_PRICE_PLAN"

    /** 聚水潭订单明细 */
    const val JST_ORDER = "JST_ORDER"

    /** 任务类型 -> 队列任务类型 */
    fun jobTypeOf(taskType: String): String = "IMPORT_$taskType"
}
