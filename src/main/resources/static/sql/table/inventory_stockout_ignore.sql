-- 断货预估忽略款式（按款号 osn 忽略整款预警）
CREATE TABLE IF NOT EXISTS `inventory_stockout_ignore` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `osn` varchar(64) NOT NULL COMMENT '款号',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '忽略时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_stockout_ignore_osn` (`osn`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='断货预估忽略款式';
