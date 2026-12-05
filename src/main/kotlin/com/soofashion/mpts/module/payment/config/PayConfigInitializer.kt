package com.soofashion.mpts.module.payment.config

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.system.dao.SysConfigMapper
import com.soofashion.mpts.module.system.entity.SysConfigEntity
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component

/**
 * payment 模块自有 sys_config 初始化器：
 * 启动时对本模块负责的 key “不存在则插入”，不修改 system 模块文件、不覆盖已有值。
 * 以 ApplicationRunner 在自动建表之后执行，空库启动时 sys_config 尚不存在也不会失败。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 4)
class PayConfigInitializer(
    private val sysConfigMapper: SysConfigMapper
) : ApplicationRunner {
    private val log = LoggerFactory.getLogger(javaClass)

    companion object {
        /** key -> (默认值, 备注) */
        val DEFAULTS: LinkedHashMap<String, Pair<String, String>> = linkedMapOf(
            "pay.enabled" to ("false" to "支付总开关 true/false"),
            // 支付宝
            "pay.alipay.enabled" to ("false" to "支付宝通道开关"),
            "pay.alipay.sandbox" to ("true" to "支付宝是否沙箱 true=沙箱/false=正式"),
            "pay.alipay.gateway" to ("" to "支付宝网关覆盖（留空按沙箱/正式自动推导）"),
            "pay.alipay.app_id" to ("" to "支付宝应用APPID"),
            "pay.alipay.private_key" to ("" to "支付宝应用私钥(PKCS8)"),
            "pay.alipay.public_key" to ("" to "支付宝公钥"),
            "pay.alipay.notify_url" to ("" to "支付宝异步通知地址"),
            "pay.alipay.return_url" to ("" to "支付宝同步跳转地址"),
            // 微信
            "pay.wechat.enabled" to ("false" to "微信支付通道开关"),
            "pay.wechat.app_id" to ("" to "微信公众号/小程序APPID"),
            "pay.wechat.mch_id" to ("" to "微信支付商户号"),
            "pay.wechat.api_v3_key" to ("" to "微信支付APIv3密钥"),
            "pay.wechat.cert_serial_no" to ("" to "商户证书序列号"),
            "pay.wechat.private_key" to ("" to "商户私钥(PKCS8 PEM正文)"),
            "pay.wechat.notify_url" to ("" to "微信支付异步通知地址"),
            // 演示
            "pay.mock.enabled" to ("false" to "dev 演示用 mock 支付通道（禁止正式环境开启）")
        )
    }

    override fun run(args: ApplicationArguments) {
        var inserted = 0
        DEFAULTS.forEach { (key, pair) ->
            val exists = sysConfigMapper.selectCount(
                QueryWrapper<SysConfigEntity>().eq("config_key", key)
            ) ?: 0L
            if (exists == 0L) {
                sysConfigMapper.insert(
                    SysConfigEntity(
                        configKey = key,
                        configValue = pair.first,
                        remark = pair.second
                    )
                )
                inserted++
            }
        }
        log.info("payment 配置初始化完成，新增缺失 key {} 个（共 {} 个）", inserted, DEFAULTS.size)
    }
}
