-- 罗盘款式批量监控
-- 1) 扩展 compass_sku_sales：曝光/收藏/加购/三级分类（旧数据默认 0，重新导入后生效）
-- 2) 新建批次、款式快照、手动标签三张表
--
-- 注意：MySQL 8.0 不支持 ADD COLUMN IF NOT EXISTS，若这些列已存在请跳过第一条 ALTER。

ALTER TABLE `compass_sku_sales`
  ADD COLUMN `category_id` VARCHAR(64) DEFAULT NULL COMMENT '三级分类Id' AFTER `goods_type`,
  ADD COLUMN `category_name` VARCHAR(128) DEFAULT NULL COMMENT '三级分类名称' AFTER `category_id`,
  ADD COLUMN `exposure_uv` INT NOT NULL DEFAULT 0 COMMENT '曝光UV' AFTER `detail_uv`,
  ADD COLUMN `favorite_count` INT NOT NULL DEFAULT 0 COMMENT '收藏人数' AFTER `exposure_uv`,
  ADD COLUMN `cart_uv` INT NOT NULL DEFAULT 0 COMMENT '加购UV(加购用户数)' AFTER `favorite_count`,
  ADD COLUMN `interest_count` INT NOT NULL DEFAULT 0 COMMENT '兴趣人数' AFTER `cart_uv`;

CREATE TABLE IF NOT EXISTS `compass_monitor_batch` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  `name` VARCHAR(100) NOT NULL COMMENT '批次名称',
  `start_date` DATE NOT NULL COMMENT '统计开始日期',
  `end_date` DATE NOT NULL COMMENT '统计结束日期',
  `high_exposure_ratio` DECIMAL(10,4) NOT NULL DEFAULT 2.0000 COMMENT '高曝光：品类平均曝光倍率',
  `low_exposure_ratio` DECIMAL(10,4) NOT NULL DEFAULT 0.5000 COMMENT '低曝光：品类平均曝光倍率',
  `low_exposure_actual` INT NOT NULL DEFAULT 100 COMMENT '低曝光实际值',
  `high_exposure_actual` INT NOT NULL DEFAULT 1000 COMMENT '高曝光实际值',
  `high_click_rate` DECIMAL(10,4) NOT NULL DEFAULT 7.0000 COMMENT '高点击率(%)',
  `low_click_rate` DECIMAL(10,4) NOT NULL DEFAULT 3.5000 COMMENT '低点击率(%)',
  `high_fav_cart_ratio` DECIMAL(10,4) NOT NULL DEFAULT 2.5000 COMMENT '高收藏加购：品类平均倍率',
  `low_fav_cart_ratio` DECIMAL(10,4) NOT NULL DEFAULT 0.5000 COMMENT '低收藏加购：品类平均倍率',
  `low_fav_cart_actual` INT NOT NULL DEFAULT 2 COMMENT '低收藏加购实际值',
  `high_fav_cart_actual` INT NOT NULL DEFAULT 10 COMMENT '高收藏加购实际值',
  `hot_daily_sales` DECIMAL(14,3) NOT NULL DEFAULT 10.000 COMMENT '爆款日均销售标准',
  `warm_daily_sales` DECIMAL(14,3) NOT NULL DEFAULT 3.000 COMMENT '热销款日均销售标准',
  `slow_daily_sales` DECIMAL(14,3) NOT NULL DEFAULT 0.100 COMMENT '滞销款日均销售标准',
  `style_count` INT NOT NULL DEFAULT 0 COMMENT '快照款式数',
  `data_days` INT NOT NULL DEFAULT 0 COMMENT '区间内实际有数据的天数',
  `computed_at` DATETIME DEFAULT NULL COMMENT '最近计算时间',
  `created_by` VARCHAR(64) NOT NULL DEFAULT '' COMMENT '创建人',
  `create_time` DATETIME DEFAULT NULL COMMENT '创建时间',
  `update_time` DATETIME DEFAULT NULL COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_start_end` (`start_date`,`end_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='罗盘款式监控批次';

CREATE TABLE IF NOT EXISTS `compass_monitor_style` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  `batch_id` BIGINT NOT NULL COMMENT '监控批次ID',
  `osn` VARCHAR(64) NOT NULL COMMENT '款号',
  `style_name` VARCHAR(255) NOT NULL DEFAULT '' COMMENT '款式名称',
  `image_url` VARCHAR(512) DEFAULT NULL COMMENT '款式图片',
  `category_id` VARCHAR(64) DEFAULT NULL COMMENT '三级分类Id',
  `category_name` VARCHAR(128) NOT NULL DEFAULT '未分类' COMMENT '三级分类名称',
  `msn_count` INT NOT NULL DEFAULT 0 COMMENT '货号数',
  `active_days` INT NOT NULL DEFAULT 0 COMMENT '区间内有数据的天数',
  `exposure_uv` BIGINT NOT NULL DEFAULT 0 COMMENT '曝光UV合计',
  `detail_uv` BIGINT NOT NULL DEFAULT 0 COMMENT '商详UV合计',
  `favorite_count` BIGINT NOT NULL DEFAULT 0 COMMENT '收藏人数合计',
  `cart_uv` BIGINT NOT NULL DEFAULT 0 COMMENT '加购UV合计',
  `fav_cart_count` BIGINT NOT NULL DEFAULT 0 COMMENT '收藏+加购合计',
  `sales_qty` INT NOT NULL DEFAULT 0 COMMENT '销量合计',
  `sales_amount` DECIMAL(14,2) NOT NULL DEFAULT 0 COMMENT '销售额合计',
  `click_rate` DECIMAL(10,2) NOT NULL DEFAULT 0 COMMENT '点击率(%) = 商详UV/曝光UV*100',
  `daily_sales` DECIMAL(14,3) NOT NULL DEFAULT 0 COMMENT '日均销量',
  `exposure_ratio` DECIMAL(12,4) NOT NULL DEFAULT 0 COMMENT '曝光/品类平均曝光',
  `fav_cart_ratio` DECIMAL(12,4) NOT NULL DEFAULT 0 COMMENT '收藏加购/品类平均收藏加购',
  `auto_tags` VARCHAR(255) NOT NULL DEFAULT '' COMMENT '自动标签，逗号分隔',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_batch_osn` (`batch_id`,`osn`),
  KEY `idx_batch_category` (`batch_id`,`category_name`),
  KEY `idx_batch_exposure` (`batch_id`,`exposure_uv`),
  KEY `idx_batch_daily` (`batch_id`,`daily_sales`),
  KEY `idx_batch_sales` (`batch_id`,`sales_qty`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='罗盘款式监控快照';

CREATE TABLE IF NOT EXISTS `compass_monitor_style_tag` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  `batch_id` BIGINT NOT NULL COMMENT '监控批次ID',
  `osn` VARCHAR(64) NOT NULL COMMENT '款号',
  `tag` VARCHAR(32) NOT NULL COMMENT '手动标签',
  `created_by` VARCHAR(64) NOT NULL DEFAULT '' COMMENT '操作人',
  `create_time` DATETIME DEFAULT NULL COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_batch_osn_tag` (`batch_id`,`osn`,`tag`),
  KEY `idx_batch_tag` (`batch_id`,`tag`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='罗盘款式手动标签';
