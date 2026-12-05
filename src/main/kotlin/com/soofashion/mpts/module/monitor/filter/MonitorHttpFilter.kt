package com.soofashion.mpts.module.monitor.filter

import com.soofashion.mpts.module.monitor.service.HttpMetricsService
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

/**
 * 记录接口耗时、状态码，并给每次请求分配 traceId。
 *
 * traceId 会写入 MDC 与响应头 X-Trace-Id，便于把「接口列表里的慢请求」与日志文件中的记录对上。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 100)
class MonitorHttpFilter(
    private val httpMetricsService: HttpMetricsService
) : OncePerRequestFilter() {

    private val log = LoggerFactory.getLogger(MonitorHttpFilter::class.java)

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain
    ) {
        val uri = request.requestURI
        val method = request.method
        val skip = method.equals("OPTIONS", ignoreCase = true) ||
            uri.startsWith("/uploads") ||
            uri.startsWith("/static") ||
            uri.startsWith("/api/monitor") ||
            uri == "/error"

        if (skip) {
            filterChain.doFilter(request, response)
            return
        }

        val traceId = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
        val start = System.nanoTime()
        var status = 200
        MDC.put("traceId", traceId)
        response.setHeader("X-Trace-Id", traceId)
        httpMetricsService.begin()

        try {
            filterChain.doFilter(request, response)
            status = response.status
        } catch (e: Exception) {
            status = 500
            throw e
        } finally {
            httpMetricsService.end()
            val durationMs = (System.nanoTime() - start) / 1_000_000
            runCatching {
                httpMetricsService.record(
                    method = method,
                    path = uri,
                    status = status,
                    durationMs = durationMs,
                    ip = clientIp(request),
                    traceId = traceId
                )
            }
            if (durationMs >= 1000) {
                log.warn("SLOW {} {} status={} cost={}ms traceId={}", method, uri, status, durationMs, traceId)
            }
            MDC.remove("traceId")
        }
    }

    private fun clientIp(request: HttpServletRequest): String {
        val forwarded = request.getHeader("X-Forwarded-For")
        if (!forwarded.isNullOrBlank()) {
            return forwarded.split(",").first().trim().take(64)
        }
        return (request.getHeader("X-Real-IP") ?: request.remoteAddr ?: "").take(64)
    }
}
