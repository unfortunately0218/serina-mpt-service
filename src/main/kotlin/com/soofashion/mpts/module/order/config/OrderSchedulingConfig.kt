package com.soofashion.mpts.module.order.config

import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling

/**
 * 订单模块定时任务配置
 *
 * 项目当前未全局启用 @EnableScheduling，在此独立开启，用于：
 * - 每分钟扫描 DB 兜底取消超时未支付订单（Redis keyspace 通知不可用时的双保险）。
 */
@Configuration
@EnableScheduling
class OrderSchedulingConfig
