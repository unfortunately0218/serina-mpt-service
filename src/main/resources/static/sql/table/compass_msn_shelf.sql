-- 罗盘货号首次上架时间
-- 口径：罗盘「商品明细-货号粒度」导出表中的「首次上架时间」列，不是 MIN(stat_date)。
-- 同一货号可能对应多个商品ID（重新上架），入库取最小上架时间。

CREATE TABLE IF NOT EXISTS `compass_msn_shelf` (
  `msn` VARCHAR(64) NOT NULL COMMENT '货号',
  `first_shelf_time` DATETIME NOT NULL COMMENT '首次上架时间（罗盘导出）',
  `batch_no` VARCHAR(48) NOT NULL DEFAULT '' COMMENT '最近导入批次号',
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`msn`),
  KEY `idx_first_shelf` (`first_shelf_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='罗盘货号首次上架时间';
