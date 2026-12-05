package com.soofashion.mpts.module.order.config

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.order.constant.OrderConstants
import com.soofashion.mpts.module.system.dao.SysConfigMapper
import com.soofashion.mpts.module.system.entity.SysConfigEntity
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component

/**
 * order 模块自有配置初始化器
 *
 * 只对本模块负责的 sys_config key 做"不存在则插入"（用 SysConfigMapper，不改 system 模块）。
 * SysConfigService.setValue 只 update 已存在行，因此 key 必须先存在。
 * 以 ApplicationRunner 在自动建表之后执行，空库启动时 sys_config 尚不存在也不会失败。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 4)
class OrderConfigInitializer(
    private val sysConfigMapper: SysConfigMapper
) : ApplicationRunner {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun run(args: ApplicationArguments) {
        ensureKey(
            OrderConstants.CONFIG_PAY_TIMEOUT_MINUTES,
            OrderConstants.DEFAULT_TIMEOUT_MINUTES.toString(),
            "订单待支付超时取消时长(分钟)"
        )
    }

    private fun ensureKey(key: String, value: String, remark: String) {
        val count = sysConfigMapper.selectCount(
            QueryWrapper<SysConfigEntity>().eq("config_key", key)
        )
        if (count == 0L) {
            sysConfigMapper.insert(
                SysConfigEntity(
                    configKey = key,
                    configValue = value,
                    remark = remark
                )
            )
            log.info("订单模块初始化 sys_config 完成：{}={}", key, value)
        }
    }
}
