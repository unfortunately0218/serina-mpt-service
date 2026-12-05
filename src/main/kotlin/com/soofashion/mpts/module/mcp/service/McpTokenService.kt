package com.soofashion.mpts.module.mcp.service

import cn.hutool.json.JSONUtil
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.mcp.dao.McpTokenMapper
import com.soofashion.mpts.module.mcp.entity.McpTokenEntity
import org.springframework.stereotype.Service
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.LocalDateTime
import java.util.Base64

/**
 * MCP 访问令牌管理
 *
 * 令牌长期有效，由管理端创建/删除，创建后只返回一次完整值；
 * 数据库只保存 SHA-256 摘要，请求通过 Authorization: Bearer <token> 或连接器映射的请求头鉴权。
 */
@Service
class McpTokenService(private val tokenMapper: McpTokenMapper) {

    data class TokenPrincipal(
        val id: Long,
        val name: String,
        val ownerName: String?
    )

    data class TokenItem(
        val id: Long,
        val name: String,
        val tokenPrefix: String,
        val ownerName: String?,
        val createTime: LocalDateTime?,
        val lastUsedTime: LocalDateTime?
    )

    data class CreatedToken(
        val token: String,
        val item: TokenItem
    )

    fun list(): List<TokenItem> = tokenMapper.selectList(
        QueryWrapper<McpTokenEntity>().orderByDesc("create_time").orderByDesc("id")
    ).map { it.toItem() }

    fun create(name: String, ownerId: Long?, ownerName: String?): CreatedToken {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "令牌名称不能为空" }
        require(trimmed.length <= 50) { "令牌名称最多 50 个字符" }

        val token = TOKEN_PREFIX + randomToken()
        val entity = McpTokenEntity(
            name = trimmed,
            tokenHash = sha256(token),
            tokenPrefix = token.take(PREFIX_LENGTH),
            ownerId = ownerId,
            ownerName = ownerName,
            createTime = LocalDateTime.now()
        )
        tokenMapper.insert(entity)
        return CreatedToken(token, entity.toItem())
    }

    fun delete(id: Long): Boolean = tokenMapper.deleteById(id) > 0

    /**
     * 校验请求头中的访问令牌。
     *
     * 兼容三种携带方式：
     * - Authorization: Bearer <token>
     * - X-MCP-Key: <token>（WorkBuddy 连接器动态 API Key 的常见映射）
     * - X-Api-Key: <token>
     *
     * 连接器也可能把整个动态 Key 对象（{"key1":"<token>"}）放进同一个请求头，此时取其中任一合法令牌。
     */
    fun authenticate(headers: List<String?>): TokenPrincipal? {
        val token = headers.firstNotNullOfOrNull { extractToken(it) } ?: return null
        val entity = tokenMapper.selectOne(
            QueryWrapper<McpTokenEntity>().eq("token_hash", sha256(token))
        ) ?: return null
        touch(entity)
        return TokenPrincipal(entity.id ?: 0, entity.name.orEmpty(), entity.ownerName)
    }

    private fun touch(entity: McpTokenEntity) {
        val now = LocalDateTime.now()
        val last = entity.lastUsedTime
        // 一分钟内只落一次库，避免高频调用产生大量 UPDATE
        if (last != null && last.isAfter(now.minusMinutes(1))) return
        tokenMapper.updateById(McpTokenEntity(id = entity.id, lastUsedTime = now))
    }

    private fun McpTokenEntity.toItem() = TokenItem(
        id = id ?: 0,
        name = name.orEmpty(),
        tokenPrefix = tokenPrefix.orEmpty(),
        ownerName = ownerName,
        createTime = createTime,
        lastUsedTime = lastUsedTime
    )

    private fun extractToken(header: String?): String? {
        val raw = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (raw.startsWith("{")) {
            val obj = runCatching { JSONUtil.parseObj(raw) }.getOrNull() ?: return null
            return obj.values.mapNotNull { it?.toString()?.trim() }.firstOrNull { isToken(it) }
        }
        if (raw.startsWith("Bearer", ignoreCase = true)) {
            return raw.substring(6).trim().takeIf { isToken(it) }
        }
        return raw.takeIf { isToken(it) }
    }

    private fun isToken(value: String?): Boolean =
        value != null && value.startsWith(TOKEN_PREFIX) && value.length > TOKEN_PREFIX.length

    private fun randomToken(): String {
        val bytes = ByteArray(32)
        SECURE_RANDOM.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    companion object {
        const val TOKEN_PREFIX = "mpts_"
        const val AUTH_HEADER = "Authorization"
        const val MCP_KEY_HEADER = "X-MCP-Key"
        const val API_KEY_HEADER = "X-Api-Key"
        private const val PREFIX_LENGTH = 13
        private val SECURE_RANDOM = SecureRandom()
    }
}
