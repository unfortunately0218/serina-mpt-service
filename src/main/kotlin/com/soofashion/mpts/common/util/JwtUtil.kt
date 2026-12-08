package com.soofashion.mpts.common.util

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.auth0.jwt.interfaces.DecodedJWT
import com.soofashion.mpts.module.system.service.SysConfigService
import org.springframework.stereotype.Component
import java.util.*

@Component
class JwtUtil(private val sysConfigService: SysConfigService) {
    /**
     * 访问令牌有效期。
     *
     * 原先固定 1 分钟：监控台每 5 秒轮询，令牌一到期接口就先返回 401 再靠 refresh 换新，
     * 跨端口/跨域访问时 refresh cookie 传不过去，表现为"已登录却周期性 401"。
     * 改为可配置，默认 30 分钟，仍保留 refresh 机制兜底。
     */
    val accessTokenExpire: Long
        get() = sysConfigService.getLong("jwt.access.expire.ms", DEFAULT_ACCESS_EXPIRE_MS)
            .takeIf { it > 0 } ?: DEFAULT_ACCESS_EXPIRE_MS

    /**
     * 获取JWT签名密钥
     */
    fun getJwtSecret(): String {
        return sysConfigService.getValue("jwt.key")
    }

    /**
     * 获取JWT过期时间（毫秒）
     * @param isBackend true=后端管理端 / false=前端用户端
     */
    fun getJwtExpire(isBackend: Boolean = true): Long {
        val key = if (isBackend) "jwt.backend.expire.ms" else "jwt.frontend.expire.ms"
        return sysConfigService.getValue(key).toLong()
    }

    /**
     * 生成访问令牌（短有效期）
     */
    fun genAccessToken(username: String? = null): String {
        val secret = getJwtSecret()
        val expireMs = accessTokenExpire // 使用短过期时间
        val algorithm = Algorithm.HMAC256(secret)

        val now = Date()
        val expireDate = Date(now.time + expireMs)

        return JWT.create()
            .withClaim("username", username)
            .withClaim("tokenType", "access") // 标记token类型
            .withIssuedAt(now)
            .withExpiresAt(expireDate)
            .sign(algorithm)
    }

    /**
     * 生成刷新令牌（长有效期）
     */
    fun genRefreshToken(
        username: String? = null,
        isBackend: Boolean = true
    ): String {
        val secret = getJwtSecret()
        val expireMs = getJwtExpire(isBackend)
        val algorithm = Algorithm.HMAC256(secret)

        val now = Date()
        val expireDate = Date(now.time + expireMs)

        return JWT.create()
            .withClaim("username", username)
            .withClaim("tokenType", "refresh")
            .withIssuedAt(now)
            .withExpiresAt(expireDate)
            .sign(algorithm)
    }

    /**
     * 验证token合法性并解析
     */
    fun verifyToken(token: String): DecodedJWT {
        val algorithm = Algorithm.HMAC256(getJwtSecret())
        return JWT.require(algorithm)
            .build()
            .verify(token)
    }

    /**
     * 从token中解析username
     */
    fun getUsernameFromToken(token: String): String? {
        val decodedJwt = verifyToken(token)
        return decodedJwt.getClaim("username").asString()
    }

    /**
     * 仅接受访问令牌：刷新令牌有效期长，不能作为 Bearer 访问 API。
     */
    fun parseAccessUsername(token: String): String? {
        val decoded = verifyToken(token)
        if (decoded.getClaim("tokenType").asString() != "access") return null
        return decoded.getClaim("username").asString()
    }

    /**
     * 获取token类型（access / refresh）
     */
    fun getTokenType(token: String): String? {
        val decodedJwt = verifyToken(token)
        return decodedJwt.getClaim("tokenType").asString()
    }

    /**
     * 获取 token 过期时间（绝对时间戳，毫秒）
     */
    fun getExpireAt(token: String): Long {
        val decodedJwt = verifyToken(token)
        // expiresAt.time 已是绝对时间戳，直接返回（用于计算 cookie 剩余有效期）
        return decodedJwt.expiresAt.time
    }

    companion object {
        /** 访问令牌默认有效期：30 分钟（sys_config `jwt.access.expire.ms` 可覆盖） */
        const val DEFAULT_ACCESS_EXPIRE_MS = 30 * 60 * 1000L
    }
}