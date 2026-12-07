-- 商品销售分层计算结果表
-- 一个款（osn）可同时命中多个分层：tier 为销量分层（1-5，单选），tags 为季节/状态附加分层（多选）
CREATE TABLE IF NOT EXISTS `product_sales_tier`
(
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `osn`            VARCHAR(64)  NOT NULL COMMENT '款号',
    `tier`           TINYINT      NOT NULL DEFAULT 0 COMMENT '销量分层：1爆款 2畅销款 3平销款 4动销款 5滞销款 0未计算',
    `tags`           VARCHAR(255) NOT NULL DEFAULT '[]' COMMENT '附加分层（JSON 数组）：过季下架款 / 非应季爆款 / 应季款',
    `sales_qty_7d`   BIGINT       NOT NULL DEFAULT 0 COMMENT '近 7 天销量',
    `sales_qty_30d`  BIGINT       NOT NULL DEFAULT 0 COMMENT '近 30 天销量',
    `daily_sales`    DECIMAL(12, 2) NOT NULL DEFAULT 0.00 COMMENT '日销售（近 7 天销量 / 7）',
    `season`         VARCHAR(16)  NOT NULL DEFAULT '' COMMENT '款号推导季节，如 2026冬',
    `calc_at`        DATETIME              DEFAULT NULL COMMENT '计算时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_osn` (`osn`),
    KEY `idx_tier` (`tier`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  AUTO_INCREMENT = 1000000 COMMENT ='商品销售分层计算结果';
