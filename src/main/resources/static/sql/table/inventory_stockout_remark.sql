-- 断货预估货号备注（按货号 msn 记录人工备注，供筛选与协作）
CREATE TABLE IF NOT EXISTS `inventory_stockout_remark` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `msn` varchar(64) NOT NULL COMMENT '货号',
  `remark` varchar(500) NOT NULL DEFAULT '' COMMENT '备注内容',
  `expire_time` datetime DEFAULT NULL COMMENT '备注有效期，到期后自动失效',
  `update_by` varchar(64) DEFAULT NULL COMMENT '最后修改人',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_stockout_remark_msn` (`msn`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='断货预估货号备注';
