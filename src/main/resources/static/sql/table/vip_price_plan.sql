-- 唯品会价格体系（货号维度维护五档价格）
CREATE TABLE IF NOT EXISTS `vip_price_plan` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    `msn` VARCHAR(64) NOT NULL COMMENT '货号',
    `osn` VARCHAR(64) NOT NULL DEFAULT '' COMMENT '款号',
    `daily_price` DECIMAL(12, 2) NULL COMMENT '日常活动价',
    `gold_price` DECIMAL(12, 2) NULL COMMENT '黄金等级价',
    `platinum_price` DECIMAL(12, 2) NULL COMMENT '白金等级价',
    `super_platinum_price` DECIMAL(12, 2) NULL COMMENT '超白金new价',
    `special_price` DECIMAL(12, 2) NULL COMMENT '特批活动价',
    `remark` VARCHAR(255) NOT NULL DEFAULT '' COMMENT '备注',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator` VARCHAR(64) NOT NULL DEFAULT 'system' COMMENT '操作人',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_msn` (`msn`),
    KEY `idx_osn` (`osn`)
) ENGINE = InnoDB AUTO_INCREMENT = 1000000 DEFAULT CHARSET = utf8mb4 COMMENT = '唯品会价格体系（货号维度）';
