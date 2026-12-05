-- 用户操作日志（后台操作、登录认证、页面访问埋点）
create table if not exists sys_operation_log(
    id bigint auto_increment primary key comment '日志ID',
    user_id bigint default null comment '操作人ID',
    username varchar(64) default null comment '操作人账号',
    module varchar(64) not null comment '功能模块',
    action varchar(64) not null comment '操作动作',
    log_type varchar(16) not null default 'OPERATION' comment '日志类型：OPERATION/AUTH/PAGE_VIEW',
    request_method varchar(16) default null comment 'HTTP方法',
    request_uri varchar(512) default null comment '请求地址',
    controller_method varchar(255) default null comment '后端方法',
    params text comment '请求参数（已脱敏）',
    ip varchar(64) default null comment '客户端IP',
    user_agent varchar(500) default null comment 'User-Agent',
    status tinyint not null default 1 comment '结果：1成功 0失败',
    error_msg varchar(1000) default null comment '失败原因',
    duration_ms bigint not null default 0 comment '耗时(毫秒)',
    create_time datetime not null default current_timestamp comment '操作时间',
    key idx_create_time(create_time),
    key idx_user_time(user_id, create_time),
    key idx_module_time(module, create_time),
    key idx_type_time(log_type, create_time)
) engine=innodb default charset=utf8mb4 comment '系统操作日志';
