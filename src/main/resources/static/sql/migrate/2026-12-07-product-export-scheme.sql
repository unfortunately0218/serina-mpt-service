-- 2026-12-07 货盘表导出维度方案（勾选维度保存到服务器）
CREATE TABLE IF NOT EXISTS `product_export_scheme`
(
    `id`           BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `name`         VARCHAR(30) NOT NULL COMMENT '方案名称',
    `export_type`  VARCHAR(16) NOT NULL DEFAULT 'OFFERING' COMMENT '导出类型：OFFERING 货盘表',
    `fields_json`  TEXT        NOT NULL COMMENT '导出维度 key 的 JSON 数组（顺序即列顺序）',
    `is_default`   TINYINT     NOT NULL DEFAULT 0 COMMENT '是否默认方案：1 是 0 否',
    `created_by`   VARCHAR(64) NOT NULL COMMENT '创建人',
    `create_time`  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_creator_type_name` (`created_by`, `export_type`, `name`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  AUTO_INCREMENT = 1000000 COMMENT ='商品导出方案';
