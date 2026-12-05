CREATE TABLE IF NOT EXISTS `warehouse_prefix_config` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `prefix`          VARCHAR(32)  NOT NULL COMMENT '款号前缀',
    `warehouse_name`  VARCHAR(64)  NOT NULL COMMENT '仓库名称',
    `remark`          VARCHAR(255) NOT NULL DEFAULT '' COMMENT '备注',
    `create_time`     DATETIME     NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`     DATETIME     NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_prefix` (`prefix`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='款号前缀分仓配置';
