CREATE TABLE IF NOT EXISTS `mcp_token` (
    `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    `name` varchar(50) NOT NULL COMMENT '名称/用途',
    `token_hash` char(64) NOT NULL COMMENT '令牌 SHA-256 摘要',
    `token_prefix` varchar(16) NOT NULL COMMENT '令牌前缀（展示用）',
    `owner_id` bigint NULL COMMENT '创建人ID',
    `owner_name` varchar(64) NULL COMMENT '创建人',
    `last_used_time` datetime NULL COMMENT '最近使用时间',
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_token_hash` (`token_hash`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='MCP 访问令牌';
