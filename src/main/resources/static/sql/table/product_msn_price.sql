-- 商品货号含税成本及唯品会底价（以货号 = 款号 + 色号为唯一维度）
CREATE TABLE IF NOT EXISTS `product_msn_price` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    `osn` VARCHAR(64) NOT NULL DEFAULT '' COMMENT '款号',
    `msn` VARCHAR(64) NOT NULL DEFAULT '' COMMENT '货号（款号+色号）',
    `color` VARCHAR(64) NOT NULL DEFAULT '' COMMENT '色号/颜色',
    `cost_price` DECIMAL(12, 2) NULL COMMENT '含税成本',
    `floor_price` DECIMAL(12, 2) NULL COMMENT '唯品会底价（可为空）',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `creator` VARCHAR(64) NOT NULL DEFAULT 'system' COMMENT '操作人',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_msn` (`msn`),
    KEY `idx_osn` (`osn`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '商品货号含税成本及唯品会底价';
