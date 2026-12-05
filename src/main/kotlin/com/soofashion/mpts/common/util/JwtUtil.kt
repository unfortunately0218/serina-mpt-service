package com.soofashion.mpts.common.util

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.auth0.jwt.interfaces.DecodedJWT
import com.soofashion.mpts.module.system.service.SysConfigService
import org.springframework.stereotype.Component
import java.util.*

@Component
class JwtUtil(private val sysConfigService: SysConfigService) {
    // 访问令牌有效期仅1分钟
    val accessTokenExpire = 60 * 1000L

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
}