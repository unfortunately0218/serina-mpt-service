package com.soofashion.mpts.module.mcp.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/**
 * MCP 访问令牌 mcp_token
 *
 * 只保存令牌的 SHA-256 摘要，完整令牌仅在创建时返回一次。
 */
@TableName("mcp_token")
data class McpTokenEntity(

    @TableId(type = IdType.AUTO)
    var id: Long? = null,

    /** 名称/用途，如 Cursor、自动化脚本 */
    var name: String? = null,

    /** SHA-256(token) 十六进制 */
    @TableField("token_hash")
    var tokenHash: String? = null,

    /** 令牌前缀（展示用，不含完整令牌） */
    @TableField("token_prefix")
    var tokenPrefix: String? = null,

    /** 创建人 */
    @TableField("owner_id")
    var ownerId: Long? = null,

    @TableField("owner_name")
    var ownerName: String? = null,

    /** 最近一次使用时间 */
    @TableField("last_used_time")
    var lastUsedTime: LocalDateTime? = null,

    var createTime: LocalDateTime? = null
) : Serializable
