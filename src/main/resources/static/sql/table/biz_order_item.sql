-- 订单明细表（价格与商品信息快照，不依赖后续改价）
create table if not exists biz_order_item(
    id bigint auto_increment primary key comment '明细ID',
    order_no varchar(32) not null comment '订单号',
    sku_id bigint not null comment 'SKU ID',
    product_id bigint not null default 0 comment '商品ID(快照)',
    osn varchar(64) default null comment '款号(快照)',
    msn varchar(128) default null comment '货号(快照)',
    barcode varchar(32) default null comment '条码(快照)',
    color varchar(32) not null default '' comment '颜色(快照)',
    size varchar(32) not null default '' comment '尺码(快照)',
    product_name varchar(255) default null comment '商品名称(快照)',
    product_image varchar(500) default null comment '商品列表图URL(快照)',
    unit_price decimal(10,2) not null default 0 comment '成交单价(快照)',
    quantity int not null default 1 comment '数量',
    subtotal decimal(10,2) not null default 0 comment '小计(=unit_price*quantity)',
    create_time datetime default current_timestamp comment '创建时间',
    index idx_order_no(order_no)
) engine=innodb comment '订单明细表';
