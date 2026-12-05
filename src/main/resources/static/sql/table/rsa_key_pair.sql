CREATE TABLE IF NOT EXISTS `rsa_key_pair` (
    `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    `public_key` varchar(500) NOT NULL COMMENT 'RSA公钥',
    `private_key` varchar(1000) NOT NULL COMMENT 'RSA私钥',
    `expire_time` datetime NOT NULL COMMENT '过期时间',
    `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `used` tinyint(1) DEFAULT '0' COMMENT '是否使用 0未使用 1已使用',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_public_key` (`public_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='RSA密钥对表';