CREATE TABLE IF NOT EXISTS `app_secret` (
    `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    `app_id` varchar(64) NOT NULL COMMENT '客户端唯一标识',
    `app_secret` varchar(128) NOT NULL COMMENT '签名密钥（AES加密存储）',
    `enabled` tinyint NOT NULL DEFAULT '1' COMMENT '是否启用 1=启用 0=禁用',
    `secret_version` int NOT NULL DEFAULT '1' COMMENT '密钥版本，用于轮换',
    `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
    `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    `expire_time` datetime NULL COMMENT '密钥过期时间，NULL=永久有效',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_app_id` (`app_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='客户端签名密钥表';