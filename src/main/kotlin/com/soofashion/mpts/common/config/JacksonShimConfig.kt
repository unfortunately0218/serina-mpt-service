package com.soofashion.mpts.common.config

import com.fasterxml.jackson.databind.ObjectMapper
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * 兼容装配：商品导入模块（ImportTaskService）仍使用 Jackson2 的
 * com.fasterxml.jackson.databind.ObjectMapper。Spring Boot 4 默认只装配
 * tools.jackson 的 ObjectMapper，这里补一个 Jackson2 Bean 以保证容器启动，
 * 不改动商品业务代码本身。
 */
@Configuration
class JacksonShimConfig {

    @Bean
    fun jackson2ObjectMapper(): ObjectMapper = ObjectMapper()
}
