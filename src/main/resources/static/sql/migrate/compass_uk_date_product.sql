-- 罗盘货号销售明细：行唯一键改为 (stat_date, product_id)
-- 背景：同一货号可能对应多个商品ID（重新上架等），按 (stat_date, msn) 去重会让同日两条互相覆盖。
-- 应用启动时 AppInitConfig 会自动检测并执行，本文件用于手工执行/审阅。
-- 先加新键再删旧键：新键创建失败（如存在重复商品行）时保留旧键，避免表失去唯一约束。

ALTER TABLE `compass_sku_sales`
  ADD UNIQUE KEY `uk_date_product` (`stat_date`, `product_id`);

ALTER TABLE `compass_sku_sales`
  DROP INDEX `uk_date_msn`;
