package com.soofashion.mpts.common.config

import com.soofashion.mpts.common.util.Md5Util
import com.soofashion.mpts.common.util.WebTypeUtil
import com.soofashion.mpts.common.vo.ResponseResult
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import org.springframework.web.method.HandlerMethod
import org.springframework.web.servlet.HandlerInterceptor
import tools.jackson.databind.ObjectMapper
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.Any

@Component
class OriginInterceptor(
    private val webTypeUtil: WebTypeUtil,
    private val objectMapper: ObjectMapper
): HandlerInterceptor {
    @Value($$"${system.x-header-a}")
    private lateinit var allowXHeaderA: String

    override fun preHandle(request: HttpServletRequest, response: HttpServletResponse, handler: Any): Boolean {
        // OPTIONS 预检请求直接放行，由 CORS 配置处理
        if ("OPTIONS".equals(request.method, ignoreCase = true)) return true
        
        // 如果不是控制器方法，直接放行
        if (handler !is HandlerMethod) return true

        // 非法来源的返回内容
        val responseEntity = ResponseResult.build<Any>(HttpStatus.FORBIDDEN, msg = "非法来源")

        // 转为JSON
        val responseJson = objectMapper.writeValueAsString(responseEntity)

        // 设置响应体字符集（不设 Content-Type 时浏览器可能按非 UTF-8 解析）
        response.characterEncoding = "UTF-8"
        response.contentType = "application/json;charset=UTF-8"

        // 获取请求头中的X-Header-A、X-Header-Key
        // 注意：multipart 请求会被包装为 StandardMultipartHttpServletRequest，不能强转 ReusableRequestWrapper
        val xHeaderA = request.getHeader("X-Header-A")
        val xHeaderKey = request.getHeader("X-Header-Key")

        // 获取今天的日期yyyyMMdd
        val today = SimpleDateFormat("yyyyMMdd").format(Date())
        val md5 = Md5Util.md5Encode(today)

        // 检查X-Header-A和X-Header-Key是否匹配
        if (xHeaderA != allowXHeaderA || xHeaderKey != md5) {
            // 如果不匹配，则返回错误信息
            response.status = 403
            response.writer.write(responseJson)
            return false
        }

        // 获取请求头中的Origin
        val origin = request.getHeader("Origin")

        try {
            // 根据Origin获取webType
            val webType = webTypeUtil.getWebType(origin)

            // 将webType存入request中
            request.setAttribute("webType", webType)
        } catch (_: Exception) {
            // 如果获取webType失败，则返回错误信息
            response.status = 403
            response.writer.write(responseJson)
            return false
        }

        // 返回true表示继续执行后续的拦截器和请求处理
        return true
    }
}