-- product_sku 增加锁定库存列（可售 = stock - locked_stock）
-- dev 库可手动执行
alter table product_sku
    add column locked_stock int not null default 0 comment '锁定库存(已下单未发货)' after stock;
