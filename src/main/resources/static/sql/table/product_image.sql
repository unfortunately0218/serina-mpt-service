create table if not exists product_image(
    id bigint auto_increment primary key comment '图片ID',
    osn varchar(64) not null comment '款号',
    msn varchar(128) default null comment '货号',
    image_type varchar(20) not null default 'main' comment '图片类型(list-列表图,transparent-透明图,main-主图,detail-详情图,hangtag-吊牌图)',
    url varchar(255) not null comment '图片链接',
    position int not null default 0 comment '排序(同类型内升序)',
    create_time datetime default current_timestamp comment '创建时间',
    creator varchar(32) default 'system' comment '创建人',
    index idx_osn_msn(osn, msn),
    index idx_osn_type(osn, image_type)
) engine=innodb auto_increment=10000000 comment '商品图片表';
