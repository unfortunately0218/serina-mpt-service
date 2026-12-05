CREATE TABLE IF NOT EXISTS `product_shop_shelf` (
    `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
    `osn` varchar(64) NOT NULL DEFAULT '' COMMENT '款号',
    `msn` varchar(128) DEFAULT NULL COMMENT '货号',
    `sku_id` bigint NOT NULL COMMENT 'SKU ID（product_sku.id）',
    `barcode` varchar(32) NOT NULL DEFAULT '' COMMENT '条码',
    `shelf_status` tinyint(1) NOT NULL DEFAULT 0 COMMENT '商城上架状态：1-上架，0-下架',
    `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_shop_sku` (`sku_id`),
    KEY `idx_shop_osn` (`osn`),
    KEY `idx_shop_barcode` (`barcode`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='前端商城上架SKU';
