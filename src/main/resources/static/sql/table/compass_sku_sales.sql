-- 罗盘「货号粒度销售明细」
-- 真实 17 列（无颜色/尺码/条码，均价不入库），行唯一键 (stat_date, product_id)，跨天不去重。
-- 同一货号可能对应多个商品ID（重新上架等），不能按 (stat_date, msn) 去重，否则同日后写覆盖前写。
-- 幂等：重复导入走 INSERT ... ON DUPLICATE KEY UPDATE，UK(stat_date,product_id)。

CREATE TABLE IF NOT EXISTS `compass_sku_sales` (
  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  `stat_date` DATE NOT NULL COMMENT '统计日期',
  `product_id` VARCHAR(32) NOT NULL COMMENT '平台商品ID(商品ID)',
  `product_name` VARCHAR(255) NOT NULL COMMENT '商品名称',
  `msn` VARCHAR(64) NOT NULL COMMENT '货号',
  `osn` VARCHAR(64) NOT NULL COMMENT '款号',
  `spu_id` VARCHAR(64) DEFAULT NULL COMMENT 'P_SPU_ID',
  `image_url` VARCHAR(512) DEFAULT NULL COMMENT '商品图片URL',
  `goods_type` VARCHAR(255) DEFAULT NULL COMMENT '货品类型(逗号分隔标签,可空)',
  `product_status` VARCHAR(32) NOT NULL DEFAULT '上架' COMMENT '商品状态',
  `category_id` VARCHAR(64) DEFAULT NULL COMMENT '三级分类Id',
  `category_name` VARCHAR(128) DEFAULT NULL COMMENT '三级分类名称',
  `brand_sn` VARCHAR(32) DEFAULT NULL COMMENT '品牌SN',
  `brand_name` VARCHAR(64) DEFAULT NULL COMMENT '品牌名称',
  `detail_uv` INT NOT NULL DEFAULT 0 COMMENT '商详UV',
  `exposure_uv` INT NOT NULL DEFAULT 0 COMMENT '曝光UV',
  `favorite_count` INT NOT NULL DEFAULT 0 COMMENT '收藏人数',
  `cart_uv` INT NOT NULL DEFAULT 0 COMMENT '加购UV(加购用户数)',
  `interest_count` INT NOT NULL DEFAULT 0 COMMENT '兴趣人数',
  `sales_amount` DECIMAL(14,2) NOT NULL DEFAULT 0 COMMENT '销售额',
  `sales_qty` INT NOT NULL DEFAULT 0 COMMENT '销售量',
  `reject_qty` INT NOT NULL DEFAULT 0 COMMENT '拒退数量',
  `reject_amount` DECIMAL(14,2) NOT NULL DEFAULT 0 COMMENT '拒退金额',
  `customer_count` INT NOT NULL DEFAULT 0 COMMENT '客户数',
  `brand_new_customer_count` INT NOT NULL DEFAULT 0 COMMENT '品牌新客数',
  `on_sale_stock` INT NOT NULL DEFAULT 0 COMMENT '在售库存(可能为-1)',
  `product_link` VARCHAR(512) DEFAULT NULL COMMENT '商品链接',
  `batch_no` VARCHAR(48) NOT NULL COMMENT '导入批次号',
  `imported_at` DATETIME NOT NULL COMMENT '导入时间',
  `imported_by` VARCHAR(64) NOT NULL COMMENT '导入人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_date_product` (`stat_date`,`product_id`),
  KEY `idx_date` (`stat_date`),
  KEY `idx_msn` (`msn`),
  KEY `idx_osn` (`osn`),
  -- 覆盖索引：按货号查首次出现日期（当月新品）与最近成交价，避免回表
  KEY `idx_msn_stat` (`msn`,`stat_date`,`sales_qty`,`sales_amount`),
  -- 明细默认按 日期/销售额 倒序分页，倒序索引扫描免 filesort
  KEY `idx_date_amount_id` (`stat_date`,`sales_amount`,`id`),
  -- 款式监控/商品列表：按款号查首日、区间聚合、去重货号数与近30天销量，索引覆盖免回表
  KEY `idx_osn_stat` (`osn`,`stat_date`,`msn`,`sales_qty`),
  -- 选款弹窗分类下拉：DISTINCT 分类走覆盖索引 group-by
  KEY `idx_category` (`category_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='罗盘货号粒度销售明细';
