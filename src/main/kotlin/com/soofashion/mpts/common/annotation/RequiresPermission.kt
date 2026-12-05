package com.soofashion.mpts.common.annotation

/**
 * 权限校验注解，标注在 Controller 方法上
 *
 * @param value 所需权限码（如 "product:list"），满足任意一个即放行
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class RequiresPermission(vararg val value: String)
