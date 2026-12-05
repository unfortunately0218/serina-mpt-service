package com.soofashion.mpts.common.annotation

/**
 * 操作日志埋点，标注在 Controller 方法上
 *
 * @param module 功能模块（如“商品管理”）
 * @param action 操作动作（如“新增商品”）
 * @param logParams 是否记录请求参数（敏感字段会自动脱敏）
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class OperationLog(
    val module: String,
    val action: String,
    val logParams: Boolean = true
)
