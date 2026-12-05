package com.soofashion.mpts.common.util

import kotlin.annotation.AnnotationRetention.RUNTIME
import kotlin.annotation.AnnotationTarget.FUNCTION

/**
 * 标记接口跳过签名验证
 */
@Target(FUNCTION)
@Retention(RUNTIME)
annotation class SkipSignCheck