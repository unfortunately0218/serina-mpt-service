package com.soofashion.mpts.module.aikucun.config

import com.soofashion.mpts.module.system.service.SysConfigService
import org.springframework.stereotype.Component
import java.math.BigDecimal

/**
 * 爱库存配置即时读取（凭证全部来自 sys_config，PUT 后 refreshCache 生效）。
 * key 清单见 [AikucunConfigInitializer]。
 */
@Component
class AikucunConfigStore(
    private val sysConfigService: SysConfigService
) {
    companion object {
        const val GATEWAY_PROD = "https://openapi.aikucun.com/route/rest"
        // 沙箱域名少一个 i：akucun
        const val GATEWAY_SANDBOX = "https://openapi-stable.akucun.com/route/rest"
    }

    fun str(key: String): String = sysConfigService.getValue(key).trim()

    fun bool(key: String, default: Boolean = false): Boolean =
        sysConfigService.getValue(key, default.toString()).trim().equals("true", ignoreCase = true)

    fun int(key: String, default: Int = 0): Int =
        sysConfigService.getValue(key).trim().toIntOrNull() ?: default

    fun decimal(key: String, default: String): BigDecimal =
        sysConfigService.getValue(key).trim()
            .let { if (it.isBlank()) default else it }
            .toBigDecimalOrNull() ?: default.toBigDecimal()

    // ---------- 总开关 / 环境 ----------
    fun enabled(): Boolean = bool("aikucun.enabled", false)
    fun env(): String = str("aikucun.env").ifBlank { "sandbox" }
    fun appType(): String = str("aikucun.app_type").ifBlank { "self" }

    /** 按 env 选生产/沙箱网关 */
    fun gateway(): String =
        if (env().equals("prod", ignoreCase = true)) GATEWAY_PROD else GATEWAY_SANDBOX

    // ---------- 凭证 ----------
    fun appId(): String = str("aikucun.app_id")
    fun appSecret(): String = str("aikucun.app_secret")
    fun accessToken(): String = str("aikucun.access_token")
    fun refreshToken(): String = str("aikucun.refresh_token")
    fun tokenExpireTime(): String = str("aikucun.token_expire_time")

    /** 是否配置齐全可发起调用：总开关开且 appId/appSecret 非空 */
    fun isConfigured(): Boolean = enabled() && appId().isNotBlank() && appSecret().isNotBlank()

    // ---------- 默认值 ----------
    fun shopCode(): String = str("aikucun.shop_code")
    fun defaultBrandId(): String = str("aikucun.default_brand_id")
    fun defaultCategoryCode(): String = str("aikucun.default_category_code")
    fun defaultProductTypeCode(): String = str("aikucun.default_product_type_code")
    fun sevenDayReturn(): Int = int("aikucun.seven_day_return", 1)
    fun exchangeGoods(): Boolean = bool("aikucun.exchange_goods", true)

    /** 基本属性默认值 */
    fun defaultGender(): String = str("aikucun.default_gender").ifBlank { "女" }
    fun defaultUnit(): String = str("aikucun.default_unit").ifBlank { "件" }
    fun defaultOriginCountry(): String = str("aikucun.default_origin_country").ifBlank { "中国" }

    // ---------- 价格策略 ----------
    fun supplyRatio(): BigDecimal = decimal("aikucun.price.supply_ratio", "0.4")
    fun crossedUseMarket(): Boolean = bool("aikucun.price.crossed_use_market", true)
    fun crossedRatio(): BigDecimal = decimal("aikucun.price.crossed_ratio", "1.2")
    fun lowRatio(): BigDecimal = decimal("aikucun.price.low_ratio", "1.0")
}
