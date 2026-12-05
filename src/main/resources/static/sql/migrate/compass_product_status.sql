-- 罗盘货号销售明细：新增商品状态列
-- 存量数据默认上架，后续导入按 Excel「商品状态」列更新（缺失时同样默认上架）

ALTER TABLE `compass_sku_sales`
  ADD COLUMN `product_status` VARCHAR(32) NOT NULL DEFAULT '上架' COMMENT '商品状态' AFTER `goods_type`;
