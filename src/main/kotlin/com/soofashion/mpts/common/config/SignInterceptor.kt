package com.soofashion.mpts.common.config

import com.soofashion.mpts.common.util.SignUtil
import com.soofashion.mpts.common.util.SkipSignCheck
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.sign.service.AppSecretService
import com.soofashion.mpts.module.system.service.SysConfigService
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.data.redis.core.RedisTemplate
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.method.HandlerMethod
import org.springframework.web.servlet.HandlerInterceptor
import tools.jackson.databind.ObjectMapper
import java.util.concurrent.TimeUnit

@Component
class SignInterceptor(
    private val objectMapper: ObjectMapper,
    private val appSecretService: AppSecretService,
    private val redisTemplate: RedisTemplate<String, Any>,
    private val sysConfigService: SysConfigService
) : HandlerInterceptor {

    @Value("\${spring.profiles.active}")
    private lateinit var profile: String

    companion object {

        const val HEADER_APP_ID = "appId"

        const val HEADER_SIGN = "sign"

        const val HEADER_TIMESTAMP = "timestamp"

        const val HEADER_NONCE = "nonce"
    }

    /**
     * 过期时间
     */
    private val expireMs: Long
        get() = sysConfigService
            .getLong("sign.request.expire.ms")

    override fun preHandle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        handler: Any
    ): Boolean {
        // 添加响应编码
        response.characterEncoding = "UTF-8"
        response.contentType = "application/json"

        // OPTIONS 预检请求直接放行，由 CORS 配置处理
        if ("OPTIONS".equals(request.method, ignoreCase = true)) return true

        if (handler !is HandlerMethod) {
            return true
        }

        if (
            handler.method.isAnnotationPresent(
                SkipSignCheck::class.java
            )
        ) {
            return true
        }

        try {

            /**
             * headers
             *
             * 注意：multipart 请求会被包装为 StandardMultipartHttpServletRequest，
             * 不能强转 ReusableRequestWrapper，统一使用原生 request 取 header。
             */
            val appId = request
                .getHeader(HEADER_APP_ID)
                ?.trim()

            val sign = request
                .getHeader(HEADER_SIGN)
                ?.trim()

            val timestamp = request
                .getHeader(HEADER_TIMESTAMP)
                ?.trim()

            val nonce = request
                .getHeader(HEADER_NONCE)
                ?.trim()

            checkArgument(!appId.isNullOrBlank(), "appId不能为空")

            checkArgument(!sign.isNullOrBlank(), "sign不能为空")

            checkArgument(!timestamp.isNullOrBlank(), "timestamp不能为空")

            checkArgument(!nonce.isNullOrBlank(), "nonce不能为空")

            /**
             * timestamp
             */
            val timestampLong =
                timestamp!!.toLongOrNull()
                    ?: throw IllegalArgumentException("时间戳错误")

            checkArgument(
                !SignUtil.isTimestampExpired(
                    timestampLong,
                    expireMs
                ),
                "请求已过期"
            )

            /**
             * 防重放
             */
            val nonceKey = "sign:nonce:$appId:$nonce"

            val success = redisTemplate
                .opsForValue()
                .setIfAbsent(
                    nonceKey,
                    "1",
                    expireMs,
                    TimeUnit.MILLISECONDS
                )

            checkArgument(
                success == true,
                "请求重复"
            )

            /**
             * 查询 appSecret
             */
            val appSecret = appSecretService
                .getByAppId(appId!!)
                .appSecret!!

            /**
             * method
             */
            val method = request.method

            /**
             * path
             */
            val path = request.requestURI

            /**
             * query
             */
            val query = request.queryString ?: ""

            /**
             * body（multipart 等无法重读 body 的请求按空串参与签名）
             */
            val body = if (request is ReusableRequestWrapper) request.getBody() else ""

            /**
             * server sign
             */
            val serverSign = SignUtil.generateSign(
                method = method,
                path = path,
                query = query,
                body = body,
                timestamp = timestamp,
                nonce = nonce!!,
                appSecret = appSecret
            )

            checkArgument(
                sign.equals(serverSign, true),
                "签名错误"
            )

            return true

        } catch (e: Exception) {

            response.status = 403

            response.contentType =
                "application/json;charset=UTF-8"

            response.writer.write(
                objectMapper.writeValueAsString(
                    ResponseResult.build<Any>(
                        HttpStatus.FORBIDDEN,
                        msg = if (profile == "dev") {
                            e.message ?: "签名失败"
                        } else {
                            "签名失败"
                        }
                    )
                )
            )

            return false
        }
    }

    private fun checkArgument(
        valid: Boolean,
        msg: String
    ) {
        if (!valid) {
            throw IllegalArgumentException(msg)
        }
    }
}