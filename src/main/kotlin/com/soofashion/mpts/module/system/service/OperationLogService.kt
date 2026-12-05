package com.soofashion.mpts.module.system.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.system.dao.SysOperationLogMapper
import com.soofashion.mpts.module.system.entity.SysOperationLogEntity
import com.soofashion.mpts.module.user.security.CustomUserDetails
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Service
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.Executor

/**
 * 操作日志记录与查询。
 * 写入走独立线程池，日志失败不影响业务方法。
 */
@Service
class OperationLogService(
    private val mapper: SysOperationLogMapper,
    private val objectMapper: ObjectMapper,
    @Qualifier("operationLogExecutor") private val executor: Executor
) {

    companion object {
        const val LOG_TYPE_OPERATION = "OPERATION"
        const val LOG_TYPE_AUTH = "AUTH"
        const val LOG_TYPE_PAGE_VIEW = "PAGE_VIEW"
    }

    private val log = LoggerFactory.getLogger(OperationLogService::class.java)

    fun recordOperation(
        module: String,
        action: String,
        params: String?,
        controllerMethod: String?,
        success: Boolean,
        errorMsg: String?,
        durationMs: Long
    ) {
        val request = currentRequestInfo()
        val (userId, username) = currentUser()
        save(
            SysOperationLogEntity(
                userId = userId,
                username = truncate(username, 64),
                module = truncate(module, 64) ?: "其他",
                action = truncate(action, 64) ?: "操作",
                logType = LOG_TYPE_OPERATION,
                requestMethod = request?.method,
                requestUri = truncate(request?.uri, 512),
                controllerMethod = truncate(controllerMethod, 255),
                params = truncate(params, 4000),
                ip = truncate(request?.ip, 64),
                userAgent = truncate(request?.userAgent, 500),
                status = if (success) 1 else 0,
                errorMsg = truncate(errorMsg, 1000),
                durationMs = durationMs.coerceAtLeast(0),
                createTime = LocalDateTime.now()
            )
        )
    }

    /** 登录/退出等认证事件：登录失败时 SecurityContext 中还没有用户，需显式传入账号 */
    fun recordAuth(
        userId: Long?,
        username: String?,
        action: String,
        success: Boolean,
        errorMsg: String? = null
    ) {
        val request = currentRequestInfo()
        save(
            SysOperationLogEntity(
                userId = userId,
                username = truncate(username, 64) ?: "匿名",
                module = "认证",
                action = action,
                logType = LOG_TYPE_AUTH,
                requestMethod = request?.method,
                requestUri = truncate(request?.uri, 512),
                ip = truncate(request?.ip, 64),
                userAgent = truncate(request?.userAgent, 500),
                status = if (success) 1 else 0,
                errorMsg = truncate(errorMsg, 1000),
                createTime = LocalDateTime.now()
            )
        )
    }

    /** 前端页面访问埋点 */
    fun recordPageView(path: String?, title: String?) {
        val safePath = truncate(path, 512) ?: return
        val request = currentRequestInfo()
        val (userId, username) = currentUser()
        val params = runCatching {
            objectMapper.writeValueAsString(
                mapOf("path" to safePath, "title" to (title ?: ""))
            )
        }.getOrNull()
        save(
            SysOperationLogEntity(
                userId = userId,
                username = truncate(username, 64) ?: "匿名",
                module = "页面访问",
                action = "访问页面",
                logType = LOG_TYPE_PAGE_VIEW,
                requestMethod = request?.method,
                requestUri = safePath,
                params = truncate(params, 1000),
                ip = truncate(request?.ip, 64),
                userAgent = truncate(request?.userAgent, 500),
                status = 1,
                createTime = LocalDateTime.now()
            )
        )
    }

    fun page(
        pageNum: Long,
        pageSize: Long,
        username: String?,
        module: String?,
        action: String?,
        logType: String?,
        status: Int?,
        keyword: String?,
        startDate: LocalDate?,
        endDate: LocalDate?
    ): Page<SysOperationLogEntity> {
        val wrapper = QueryWrapper<SysOperationLogEntity>()
        if (!username.isNullOrBlank()) wrapper.like("username", username.trim())
        if (!module.isNullOrBlank()) wrapper.eq("module", module.trim())
        if (!action.isNullOrBlank()) wrapper.like("action", action.trim())
        if (!logType.isNullOrBlank()) wrapper.eq("log_type", logType.trim())
        if (status != null) wrapper.eq("status", status)
        if (!keyword.isNullOrBlank()) {
            val kw = keyword.trim()
            wrapper.and {
                it.like("username", kw)
                    .or().like("module", kw)
                    .or().like("action", kw)
                    .or().like("request_uri", kw)
                    .or().like("error_msg", kw)
            }
        }
        if (startDate != null) wrapper.ge("create_time", startDate.atStartOfDay())
        if (endDate != null) wrapper.lt("create_time", endDate.plusDays(1).atStartOfDay())
        wrapper.orderByDesc("create_time").orderByDesc("id")
        val page = Page<SysOperationLogEntity>(
            pageNum.coerceAtLeast(1),
            pageSize.coerceIn(1, 200)
        )
        return mapper.selectPage(page, wrapper)
    }

    fun modules(): List<String> = mapper.selectDistinctModules()

    /**
     * 当前用户最近登录记录（个人中心安全概览用，仅返回认证类日志）
     */
    fun recentAuthEvents(username: String, limit: Int): List<SysOperationLogEntity> {
        if (username.isBlank()) return emptyList()
        val wrapper = QueryWrapper<SysOperationLogEntity>()
            .eq("username", username)
            .eq("log_type", LOG_TYPE_AUTH)
            .orderByDesc("create_time")
            .orderByDesc("id")
        val page = Page<SysOperationLogEntity>(1L, limit.coerceIn(1, 20).toLong())
        return mapper.selectPage(page, wrapper).records
    }

    private fun save(entity: SysOperationLogEntity) {
        try {
            executor.execute {
                try {
                    mapper.insert(entity)
                } catch (e: Exception) {
                    log.warn("操作日志写入失败: {}", e.message)
                }
            }
        } catch (e: Exception) {
            log.warn("操作日志任务提交失败: {}", e.message)
        }
    }

    private fun currentUser(): Pair<Long?, String?> {
        val auth = SecurityContextHolder.getContext().authentication
            ?: return null to null
        val details = auth.principal as? CustomUserDetails
        if (details != null) return details.getUserId() to details.username
        return null to auth.name?.takeUnless { it == "anonymousUser" }
    }

    private fun currentRequestInfo(): RequestInfo? {
        val attrs = RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes
            ?: return null
        val request = attrs.request
        val forwarded = request.getHeader("X-Forwarded-For")
            ?.split(',')
            ?.firstOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        return RequestInfo(
            method = request.method,
            uri = request.requestURI,
            ip = forwarded ?: request.getHeader("X-Real-IP")?.trim() ?: request.remoteAddr,
            userAgent = request.getHeader("User-Agent")
        )
    }

    private fun truncate(value: String?, max: Int): String? {
        if (value == null) return null
        return if (value.length <= max) value else value.take(max)
    }

    private data class RequestInfo(
        val method: String?,
        val uri: String?,
        val ip: String?,
        val userAgent: String?
    )
}
