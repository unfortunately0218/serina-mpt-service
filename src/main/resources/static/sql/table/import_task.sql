CREATE TABLE IF NOT EXISTS import_task (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '主键',
    task_type     VARCHAR(20)  NOT NULL COMMENT '任务类型：EXCEL / IMAGES',
    status        VARCHAR(20)  NOT NULL DEFAULT 'PENDING' COMMENT '状态：PENDING / PROCESSING / COMPLETED / FAILED',
    storage_key   VARCHAR(500) NOT NULL COMMENT '对象存储 key',
    file_name     VARCHAR(255) NOT NULL DEFAULT '' COMMENT '原始文件名',
    payload_json  TEXT         NULL COMMENT '提交参数JSON',
    result_json   TEXT         NULL COMMENT '导入结果 JSON（ImportResult 序列化）',
    error_message VARCHAR(500) NULL COMMENT '失败原因',
    created_by    VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '提交人',
    create_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    INDEX idx_status (status),
    INDEX idx_created_by (created_by)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='导入任务';
