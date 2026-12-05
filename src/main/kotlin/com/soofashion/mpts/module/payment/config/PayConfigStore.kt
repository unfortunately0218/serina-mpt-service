package com.soofashion.mpts.module.payment.config

import com.soofashion.mpts.module.system.service.SysConfigService
import org.springframework.stereotype.Component

/**
 * 支付配置读取（凭证全部来自 sys_config，运行时即时读取，PUT 后 refreshCache 生效）。
 *
 * key 清单见 [PayConfigInitializer]。
 */
@Component
class PayConfigStore(
    private val sysConfigService: SysConfigService
) {
    fun bool(key: String, default: Boolean = false): Boolean =
        sysConfigService.getValue(key, default.toString()).trim().equals("true", true)

    fun str(key: String): String = sysConfigService.getValue(key).trim()

    /** 支付总开关 */
    fun globalEnabled(): Boolean = bool("pay.enabled", false)

    // ---------- 支付宝 ----------
    fun alipayEnabled(): Boolean = bool("pay.alipay.enabled", false)

    fun alipaySandbox(): Boolean = bool("pay.alipay.sandbox", true)

    /** 网关：未显式配置时按沙箱/正式推导 */
    fun alipayGateway(): String {
        val overridden = sysConfigService.getValue("pay.alipay.gateway").trim()
        if (overridden.isNotEmpty()) return overridden
        return if (alipaySandbox()) {
            "https://openapi.sandbox.dl.alipaydev.com/gateway.do"
        } else {
            "https://openapi.alipay.com/gateway.do"
        }
    }

    fun alipayAppId(): String = str("pay.alipay.app_id")
    fun alipayPrivateKey(): String = str("pay.alipay.private_key")
    fun alipayPublicKey(): String = str("pay.alipay.public_key")
    fun alipayNotifyUrl(): String = str("pay.alipay.notify_url")
    fun alipayReturnUrl(): String = str("pay.alipay.return_url")

    // ---------- 微信 ----------
    fun wechatEnabled(): Boolean = bool("pay.wechat.enabled", false)
    fun wechatAppId(): String = str("pay.wechat.app_id")
    fun wechatMchId(): String = str("pay.wechat.mch_id")
    fun wechatApiV3Key(): String = str("pay.wechat.api_v3_key")
    fun wechatCertSerialNo(): String = str("pay.wechat.cert_serial_no")
    fun wechatPrivateKey(): String = str("pay.wechat.private_key")
    fun wechatNotifyUrl(): String = str("pay.wechat.notify_url")

    // ---------- 演示 mock ----------
    fun mockEnabled(): Boolean = bool("pay.mock.enabled", false)
}
