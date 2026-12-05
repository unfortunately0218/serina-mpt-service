-- 罗盘货号销售明细：补齐查询索引
-- 应用启动时 AppInitConfig 会自动检测并创建缺失索引，本文件用于手工执行/审阅。
-- MySQL 8 不支持 CREATE INDEX IF NOT EXISTS，重复执行前请先确认索引是否已存在。

-- 按货号查首次出现日期（当月新品）与最近成交价的覆盖索引
CREATE INDEX `idx_msn_stat` ON `compass_sku_sales` (`msn`, `stat_date`, `sales_qty`, `sales_amount`);

-- 货号销售明细按 日期/销售额/主键 倒序分页，避免全表 filesort
CREATE INDEX `idx_date_amount_id` ON `compass_sku_sales` (`stat_date`, `sales_amount`, `id`);

-- 款式监控/商品列表：按款号查首次上架日期、区间聚合、去重货号数与近30天销量，覆盖索引避免逐行回表
CREATE INDEX `idx_osn_stat` ON `compass_sku_sales` (`osn`, `stat_date`, `msn`, `sales_qty`);

-- 选款弹窗分类下拉：DISTINCT 分类走覆盖索引 group-by
CREATE INDEX `idx_category` ON `compass_sku_sales` (`category_name`);

-- 新品动销分析：按货号区间聚合指标，覆盖索引避免回表
CREATE INDEX `idx_msn_stat_metrics` ON `compass_sku_sales` (`msn`, `stat_date`, `sales_qty`, `sales_amount`, `exposure_uv`, `detail_uv`, `customer_count`);

-- 单品分析：额外聚合收藏数/加购数，延伸覆盖索引避免大区间回表
CREATE INDEX `idx_msn_stat_metrics_v2` ON `compass_sku_sales` (`msn`, `stat_date`, `sales_qty`, `sales_amount`, `exposure_uv`, `detail_uv`, `favorite_count`, `cart_uv`, `customer_count`);
