-- 罗盘款式监控：改为「选定款式 + 起始日期 + 持续监控」
-- 1) 批次结束日期改为计算得到的数据截止日期（不再由用户填写）
-- 2) 批次增加监控状态与停止时间
-- 3) 新增批次选款表，并在首次升级时用现有快照回填选款
--
-- 依赖 compass_style_monitor.sql 已执行（compass_monitor_batch / compass_monitor_style 已存在）。

ALTER TABLE `compass_monitor_batch`
  MODIFY COLUMN `end_date` DATE NULL COMMENT '最近计算的数据截止日期（系统写入）',
  ADD COLUMN `status` VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT '监控状态：ACTIVE 监控中 / STOPPED 已停止' AFTER `end_date`,
  ADD COLUMN `stopped_at` DATETIME DEFAULT NULL COMMENT '停止监控时间' AFTER `status`;

CREATE TABLE IF NOT EXISTS `compass_monitor_batch_style` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  `batch_id` BIGINT NOT NULL COMMENT '监控批次ID',
  `osn` VARCHAR(64) NOT NULL COMMENT '款号',
  `create_time` DATETIME DEFAULT NULL COMMENT '加入批次时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_batch_osn` (`batch_id`,`osn`),
  KEY `idx_osn` (`osn`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='罗盘款式监控批次选款';

-- 存量批次：把当前快照里的款式回填为已选款式，避免升级后重算为空
INSERT IGNORE INTO `compass_monitor_batch_style` (`batch_id`, `osn`, `create_time`)
SELECT DISTINCT `batch_id`, `osn`, NOW()
FROM `compass_monitor_style`;
