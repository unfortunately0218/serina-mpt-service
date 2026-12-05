package com.soofashion.mpts.common.config

import jakarta.servlet.Filter
import jakarta.servlet.FilterChain
import jakarta.servlet.ServletRequest
import jakarta.servlet.ServletResponse
import jakarta.servlet.annotation.WebFilter
import jakarta.servlet.http.HttpServletRequest
import org.springframework.stereotype.Component

@Component
@WebFilter(urlPatterns = ["/*"])
class RepeatableReadFilter : Filter {
    override fun doFilter(request: ServletRequest, response: ServletResponse, chain: FilterChain) {
        val req = request as HttpServletRequest
        // multipart 请求不包装：包装会先读完原始 body，导致 Tomcat 的 getParts() 解析出空 parts
        // （multipart 场景 SignInterceptor 已按 body="" 计算签名）
        if ((req.contentType ?: "").startsWith("multipart/")) {
            chain.doFilter(request, response)
            return
        }
        val wrapper = ReusableRequestWrapper(req) // 你自己写的包装类
        chain.doFilter(wrapper, response)
    }
}