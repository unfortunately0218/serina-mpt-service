-- 断货预估款维度补货覆盖（商品库没有该款时使用，避免改不动；商品库存在的款直接写商品表）
CREATE TABLE IF NOT EXISTS `inventory_stockout_replenish` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `osn` varchar(64) NOT NULL COMMENT '款号',
  `replenishable` tinyint(1) DEFAULT NULL COMMENT '是否可补；NULL 表示未设置',
  `lead_time_days` int DEFAULT NULL COMMENT '货期（天）；NULL 表示未设置',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_stockout_replenish_osn` (`osn`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='断货预估款补货覆盖';
