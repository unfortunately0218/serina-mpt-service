create table if not exists file_storage_record(
    id bigint auto_increment primary key comment '记录ID',
    file_hash varchar(64) not null comment '整文件内容hash(MD5/SHA-256)',
    file_name varchar(255) default null comment '原始文件名',
    storage_key varchar(512) not null comment '存储key(本地相对路径/云对象key)',
    url varchar(1024) not null comment '可访问URL',
    file_size bigint default 0 comment '文件大小(字节)',
    provider varchar(32) not null default 'local' comment '存储提供商(local/aliyun/tencent)',
    content_type varchar(128) default null comment '内容类型',
    biz_type varchar(32) default null comment '业务类型(product-image/archive 等)',
    create_time datetime default current_timestamp comment '创建时间',
    creator varchar(32) default 'system' comment '创建人',
    unique key uk_file_hash (file_hash),
    index idx_biz_type (biz_type)
) engine=innodb auto_increment=20000000 comment='文件存储记录(秒传/去重)';
