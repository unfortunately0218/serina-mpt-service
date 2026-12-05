package com.soofashion.mpts.module.aikucun.service

import com.soofashion.mpts.module.aikucun.client.AikucunApiException
import com.soofashion.mpts.module.aikucun.client.AikucunClient
import com.soofashion.mpts.module.aikucun.config.AikucunConfigStore
import com.soofashion.mpts.module.system.service.SysConfigService
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/**
 * 授权服务：自研应用直接用 appid/appsecret 签名（token 为空）；ISV 走 code 换 token / 刷新，
 * token 缓存到 sys_config。
 */
@Service
class AikucunAuthService(
    private val client: AikucunClient,
    private val cfg: AikucunConfigStore,
    private val sysConfigService: SysConfigService
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 发起业务调用时应带的 accessToken：自研为空；ISV 取缓存 */
    fun currentToken(): String {
        if (cfg.appType().equals("isv", ignoreCase = true)) return cfg.accessToken()
        return ""
    }

    /** ISV：用授权 code 换 token（aikucun.auth.token.create, id=29） */
    fun tokenByCode(code: String): Map<String, String> {
        if (code.isBlank()) throw AikucunBizException("授权 code 不能为空")
        val node = client.jsonPost("aikucun.auth.token.create", mapOf("code" to code))
        val data = node.get("data")
            ?: throw AikucunApiException("aikucun.auth.token.create", null, "响应缺少 data", node.toString())
        persist(
            accessToken = data.get("accessToken")?.asText() ?: "",
            refreshToken = data.get("refreshToken")?.asText() ?: "",
            expireTime = data.get("expireTime")?.asText() ?: ""
        )
        return mapOf(
            "accessToken" to (data.get("accessToken")?.asText() ?: ""),
            "shopCode" to (data.get("shopCode")?.asText() ?: cfg.shopCode())
        )
    }

    /** ISV：刷新 token（aikucun.auth.token.refresh, id=30） */
    fun refresh(): Map<String, String> {
        val refreshToken = cfg.refreshToken()
        if (refreshToken.isBlank()) throw AikucunBizException("尚未获取 refresh_token")
        val node = client.jsonPost("aikucun.auth.token.refresh", mapOf("refreshToken" to refreshToken))
        val data = node.get("data")
            ?: throw AikucunApiException("aikucun.auth.token.refresh", null, "响应缺少 data", node.toString())
        persist(
            accessToken = data.get("accessToken")?.asText() ?: cfg.accessToken(),
            refreshToken = data.get("refreshToken")?.asText() ?: refreshToken,
            expireTime = data.get("expireTime")?.asText() ?: ""
        )
        return mapOf("accessToken" to (data.get("accessToken")?.asText() ?: ""))
    }

    private fun persist(accessToken: String, refreshToken: String, expireTime: String) {
        sysConfigService.setValue("aikucun.access_token", accessToken)
        sysConfigService.refreshCache("aikucun.access_token")
        sysConfigService.setValue("aikucun.refresh_token", refreshToken)
        sysConfigService.refreshCache("aikucun.refresh_token")
        if (expireTime.isNotBlank()) {
            sysConfigService.setValue("aikucun.token_expire_time", expireTime)
            sysConfigService.refreshCache("aikucun.token_expire_time")
        }
        log.info("aikucun token 已更新(长度 access={}, refresh={})", accessToken.length, refreshToken.length)
    }
}
