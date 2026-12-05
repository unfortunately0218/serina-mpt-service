package com.soofashion.mpts.common.vo

import org.springframework.http.HttpStatus
import java.io.Serializable

/**
 * 全局统一返回结果（使用 Spring 官方 HttpStatus 状态码）
 */
data class ResponseResult<T>(
    val code: Int,      // 官方 HTTP 状态码
    val msg: String,    // 描述信息
    val data: T?        // 数据
) : Serializable {

    companion object {
        // 成功（默认 200）
        fun <T> success(data: T? = null): ResponseResult<T> {
            return ResponseResult(HttpStatus.OK.value(), HttpStatus.OK.reasonPhrase, data)
        }

        // 失败（默认 500）
        fun <T> error(msg: String): ResponseResult<T> {
            return ResponseResult(HttpStatus.INTERNAL_SERVER_ERROR.value(), msg, null)
        }

        // 自定义官方状态码 + 数据
        fun <T> build(status: HttpStatus, data: T? = null, msg: String? = null): ResponseResult<T> {
            return ResponseResult(status.value(), msg ?: status.reasonPhrase, data)
        }
    }
}