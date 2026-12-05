package com.soofashion.mpts.common.aspect

import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.system.service.OperationLogService
import jakarta.servlet.ServletRequest
import jakarta.servlet.ServletResponse
import org.aspectj.lang.ProceedingJoinPoint
import org.aspectj.lang.annotation.Around
import org.aspectj.lang.annotation.Aspect
import org.slf4j.LoggerFactory
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.multipart.MultipartFile
import tools.jackson.databind.ObjectMapper
import java.io.InputStream
import java.io.OutputStream

/**
 * 操作日志切面：在权限切面外层执行，权限拒绝/参数异常也会被记录。
 */
@Aspect
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
class OperationLogAspect(
    private val operationLogService: OperationLogService,
    private val objectMapper: ObjectMapper
) {

    companion object {
        private const val MAX_PARAMS_LENGTH = 4000

        /** JSON 中的敏感字段统一替换为 ****** */
        private val SENSITIVE_FIELD = Regex(
            "(?i)(\"[^\"]*(?:password|passwd|pwd|secret|token|private_?key|api_?key|access_?key|aes_?key|rsa_?key|credential|verify_?code)[^\"]*\"\\s*:\\s*)\"[^\"]*\""
        )
    }

    private val log = LoggerFactory.getLogger(OperationLogAspect::class.java)

    @Around("@annotation(operationLog)")
    fun around(joinPoint: ProceedingJoinPoint, operationLog: OperationLog): Any? {
        val startedAt = System.currentTimeMillis()
        var result: Any? = null
        var failure: Throwable? = null
        try {
            result = joinPoint.proceed()
        } catch (t: Throwable) {
            failure = t
            throw t
        } finally {
            try {
                val response = result as? ResponseResult<*>
                val success = failure == null && (response == null || response.code == 200)
                val errorMsg = failure?.message
                    ?: if (!success) response?.msg else null
                operationLogService.recordOperation(
                    module = operationLog.module,
                    action = operationLog.action,
                    params = if (operationLog.logParams) serializeArgs(joinPoint.args) else null,
                    controllerMethod = joinPoint.signature.toShortString(),
                    success = success,
                    errorMsg = errorMsg,
                    durationMs = System.currentTimeMillis() - startedAt
                )
            } catch (e: Exception) {
                log.warn("操作日志采集失败: {}", e.message)
            }
        }
        return result
    }

    private fun serializeArgs(args: Array<Any?>): String? {
        val filtered = args.filterNot {
            it is ServletRequest || it is ServletResponse || it is MultipartFile ||
                it is ByteArray || it is InputStream || it is OutputStream
        }
        if (filtered.isEmpty()) return null
        val target: Any = if (filtered.size == 1) filtered[0] as Any else filtered
        val json = try {
            objectMapper.writeValueAsString(target)
        } catch (e: Exception) {
            filtered.joinToString(prefix = "[", postfix = "]") { it?.toString() ?: "null" }
        }
        return SENSITIVE_FIELD.replace(json) { match ->
            "${match.groupValues[1]}\"******\""
        }.take(MAX_PARAMS_LENGTH)
    }
}
