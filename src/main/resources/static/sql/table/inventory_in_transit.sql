-- 补货在途（从金山文档导入：条码 / 补单数量 / 回货时间）
CREATE TABLE IF NOT EXISTS `inventory_in_transit` (
  `barcode` varchar(64) NOT NULL COMMENT '条码',
  `expected_date` date NOT NULL COMMENT '回货日期（用于筛选）',
  `qty` int NOT NULL DEFAULT 0 COMMENT '补货在途数量',
  `doc_token` varchar(128) NOT NULL DEFAULT '' COMMENT '来源金山文档ID',
  `imported_by` varchar(64) DEFAULT NULL COMMENT '导入人',
  `imported_at` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '导入时间',
  PRIMARY KEY (`barcode`, `expected_date`),
  KEY `idx_in_transit_date` (`expected_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='补货在途（金山文档导入）';
