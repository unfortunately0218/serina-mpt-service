-- 历史天气日缓存：同一城市同一天只保留一条，避免重复调用 UAPI 产生费用
CREATE TABLE IF NOT EXISTS `weather_history_daily` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  `city` VARCHAR(64) NOT NULL COMMENT '城市名',
  `stat_date` DATE NOT NULL COMMENT '天气日期',
  `weather` VARCHAR(64) DEFAULT NULL COMMENT '天气描述',
  `weather_code` INT DEFAULT NULL COMMENT '天气代码',
  `temp_max` DECIMAL(5,2) DEFAULT NULL COMMENT '最高气温(℃)',
  `temp_min` DECIMAL(5,2) DEFAULT NULL COMMENT '最低气温(℃)',
  `rain` DECIMAL(6,2) NOT NULL DEFAULT 0 COMMENT '降雨量(mm)',
  `rained` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否降雨',
  `has_data` TINYINT(1) NOT NULL DEFAULT 1 COMMENT '是否有天气数据；0 表示接口已成功返回但该日无数据',
  `source` VARCHAR(32) NOT NULL DEFAULT 'uapi' COMMENT '数据来源',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_city_date` (`city`, `stat_date`),
  KEY `idx_stat_date` (`stat_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 AUTO_INCREMENT=1000000 COMMENT='历史天气日缓存';
