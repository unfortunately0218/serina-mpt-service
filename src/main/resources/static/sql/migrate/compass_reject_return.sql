-- 罗盘货号销售明细：新增拒退数量、拒退金额
-- 拒退率 = 拒退数量 / 销售量，查询时计算，不落库

ALTER TABLE `compass_sku_sales`
  ADD COLUMN `reject_qty` INT NOT NULL DEFAULT 0 COMMENT '拒退数量' AFTER `sales_qty`,
  ADD COLUMN `reject_amount` DECIMAL(14,2) NOT NULL DEFAULT 0 COMMENT '拒退金额' AFTER `reject_qty`;
