-- 云仓库存唯一键修正：由「条码」改为「条码 + 分仓/门店」
-- 背景：同一商品会按多个分仓重复出现，旧的 uk_barcode 会让导入直接报
--       Duplicate entry 'xxx' for key 'cloud_warehouse_stock.uk_barcode'
-- 适用：历史库（CREATE TABLE IF NOT EXISTS 不会修改已存在表的索引）
-- 执行前确认无重复：SELECT barcode, branch_name, COUNT(*) FROM cloud_warehouse_stock
--                  GROUP BY barcode, branch_name HAVING COUNT(*) > 1;

ALTER TABLE `cloud_warehouse_stock`
    DROP INDEX `uk_barcode`,
    ADD UNIQUE KEY `uk_barcode_branch` (`barcode`, `branch_name`),
    ADD KEY `idx_barcode` (`barcode`);
