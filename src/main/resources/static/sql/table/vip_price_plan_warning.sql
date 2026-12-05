-- 唯品会价格体系警示（编辑/导入价格时重算，可在列表里删除）
CREATE TABLE IF NOT EXISTS `vip_price_plan_warning` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
    `msn` VARCHAR(64) NOT NULL COMMENT '货号',
    `osn` VARCHAR(64) NOT NULL DEFAULT '' COMMENT '款号',
    `code` VARCHAR(32) NOT NULL COMMENT '警示编码：OVER_BENCHMARK/GAP/COST_RATIO/FLOOR_RATIO/STYLE_DIFF',
    `detail` VARCHAR(255) NOT NULL DEFAULT '' COMMENT '警示说明（涉及等级等）',
    `levels` VARCHAR(64) NOT NULL DEFAULT '' COMMENT '涉及等级：逗号分隔的等级 id',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `creator` VARCHAR(64) NOT NULL DEFAULT 'system' COMMENT '操作人',
    PRIMARY KEY (`id`),
    KEY `idx_msn` (`msn`),
    KEY `idx_osn` (`osn`)
) ENGINE = InnoDB AUTO_INCREMENT = 1000000 DEFAULT CHARSET = utf8mb4 COMMENT = '唯品会价格体系警示';
