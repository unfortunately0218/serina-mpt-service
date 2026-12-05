-- 订单状态变更日志
create table if not exists biz_order_log(
    id bigint auto_increment primary key comment '日志ID',
    order_no varchar(32) not null comment '订单号',
    action varchar(32) not null comment '动作(place/cancel/timeout_cancel/pay/ship/confirm/close)',
    from_status tinyint default null comment '原状态',
    to_status tinyint default null comment '目标状态',
    operator varchar(64) default null comment '操作人',
    detail varchar(500) default null comment '备注',
    create_time datetime default current_timestamp comment '创建时间',
    index idx_order_no(order_no)
) engine=innodb comment '订单状态变更日志';
