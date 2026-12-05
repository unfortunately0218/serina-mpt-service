package com.soofashion.mpts.common.config

import org.springframework.context.annotation.Configuration
import org.springframework.web.servlet.config.annotation.CorsRegistry
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

@Configuration
class WebConfig(
    private val signInterceptor: SignInterceptor,
    private val originInterceptor: OriginInterceptor
) : WebMvcConfigurer {
    override fun addCorsMappings(registry: CorsRegistry) {
        registry.addMapping("/**")
            .allowedOriginPatterns("*")
            .allowedMethods("*")
            .allowedHeaders("*")
            .allowCredentials(true)
            .maxAge(3600)
    }

    override fun addInterceptors(registry: InterceptorRegistry) {
        // 渠道回调/同步返回来自支付宝/微信服务器，无固定头与签名，两个拦截器均需放行
        val payCallback = arrayOf("/api/pay/notify/**", "/api/pay/return/**")
        // MCP 客户端为外部程序，无法携带站点专有头与签名，由 MCP 端点自身校验 Bearer 令牌
        val mcp = arrayOf("/api/mcp", "/api/mcp/**")

        // ERROR 转发不参与来源/签名校验，否则真实的 404/500 会被改写成 403
        // 第一个拦截器：来源校验
        registry.addInterceptor(originInterceptor)
            .addPathPatterns("/**")
            .excludePathPatterns("/static/**", "/uploads/**", "/error", *payCallback, *mcp)

        // 第二个拦截器：签名校验（单独注册）
        registry.addInterceptor(signInterceptor)
            .addPathPatterns("/**")
            .excludePathPatterns("/static/**", "/uploads/**", "/error", *payCallback, *mcp)
    }

    override fun addResourceHandlers(registry: ResourceHandlerRegistry) {
        // 商品图片静态访问：/uploads/{osn}/... 映射到 product.upload.dir（默认 uploads/product）
        registry.addResourceHandler("/uploads/**")
            .addResourceLocations("file:uploads/product/")
    }
}