-- 商品资质：款级设置、质检报告（颜色+部位）、标签图、面料成分证明
create table if not exists product_qualification(
    osn varchar(64) not null primary key comment '款号',
    fabric_proof_required tinyint(1) not null default 0 comment '是否需要面料成分证明(1-需要，0-不需要)',
    update_time datetime not null default current_timestamp on update current_timestamp comment '更新时间',
    creator varchar(64) default null comment '更新人'
) engine=innodb default charset=utf8mb4 collate=utf8mb4_general_ci comment '商品资质设置';

create table if not exists product_qualification_report(
    id bigint auto_increment primary key comment '质检报告ID',
    osn varchar(64) not null comment '款号',
    color varchar(128) not null default '' comment '颜色（空=全部颜色）',
    part varchar(128) not null default '' comment '部位（空=全部部位）',
    material varchar(255) not null default '' comment '部位材质',
    report_no varchar(128) not null default '' comment '质检报告编号',
    storage_key varchar(512) not null comment '文件存储key',
    file_name varchar(255) not null default '' comment '原始文件名',
    file_size bigint not null default 0 comment '文件大小(字节)',
    content_type varchar(128) not null default '' comment '内容类型',
    create_time datetime not null default current_timestamp comment '创建时间',
    creator varchar(64) default null comment '创建人',
    key idx_pq_report_osn(osn),
    key idx_pq_report_key(storage_key)
) engine=innodb default charset=utf8mb4 collate=utf8mb4_general_ci comment '商品质检报告';

create table if not exists product_qualification_label(
    id bigint auto_increment primary key comment '标签图ID',
    osn varchar(64) not null comment '款号',
    storage_key varchar(512) not null comment '文件存储key',
    file_name varchar(255) not null default '' comment '原始文件名',
    file_size bigint not null default 0 comment '文件大小(字节)',
    content_type varchar(128) not null default '' comment '内容类型',
    position int not null default 0 comment '排序',
    create_time datetime not null default current_timestamp comment '创建时间',
    creator varchar(64) default null comment '创建人',
    key idx_pq_label_osn(osn)
) engine=innodb default charset=utf8mb4 collate=utf8mb4_general_ci comment '商品标签图';

create table if not exists product_qualification_fabric(
    id bigint auto_increment primary key comment '面料成分证明ID',
    osn varchar(64) not null comment '款号',
    storage_key varchar(512) not null comment '文件存储key',
    file_name varchar(255) not null default '' comment '原始文件名',
    file_size bigint not null default 0 comment '文件大小(字节)',
    content_type varchar(128) not null default '' comment '内容类型',
    create_time datetime not null default current_timestamp comment '创建时间',
    creator varchar(64) default null comment '创建人',
    key idx_pq_fabric_osn(osn)
) engine=innodb default charset=utf8mb4 collate=utf8mb4_general_ci comment '商品面料成分证明';
