-- 品牌档案：品牌名称与品牌SN绑定，商品只能引用已维护品牌
CREATE TABLE IF NOT EXISTS `product_brand` (
    `id` bigint auto_increment primary key comment '品牌ID',
    `brand_sn` varchar(32) not null comment '品牌SN',
    `brand_name` varchar(64) not null comment '品牌名称',
    `remark` varchar(255) not null default '' comment '备注',
    `create_time` datetime not null default current_timestamp comment '创建时间',
    `update_time` datetime not null default current_timestamp on update current_timestamp comment '更新时间',
    unique key `uk_brand_sn` (`brand_sn`)
) engine=innodb default charset=utf8mb4 comment '品牌档案';
