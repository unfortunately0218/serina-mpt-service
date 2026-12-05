CREATE TABLE IF NOT EXISTS `verify_code`(
    `id` bigint(20) NOT NULL AUTO_INCREMENT COMMENT '主键',
    `code` varchar(128) NOT NULL COMMENT '验证码（BCrypt）',
    `contact_id` varchar(128) NOT NULL COMMENT '联系方式',
    `contact_type` enum('email', 'phone') NOT NULL COMMENT '联系方式类型',
    `create_time` datetime NOT NULL COMMENT '创建时间',
    `expire_time` datetime NOT NULL COMMENT '过期时间',
    `used` tinyint(1) NOT NULL DEFAULT '0' COMMENT '是否已使用',
    PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='验证码表';