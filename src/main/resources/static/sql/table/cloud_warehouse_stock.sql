-- 云仓库存（唯品会「常态剩余可售库存支持客退导出」）
-- 导入策略：整表覆盖（校验全部通过后先清空再批量写入），保留最近一次导出的完整快照。
-- 业务唯一键：条码 + 分仓/门店。同一商品会按多个分仓重复出现。

CREATE TABLE IF NOT EXISTS `cloud_warehouse_stock` (
    `id`                  BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `barcode`             VARCHAR(64)  NOT NULL COMMENT '条码',
    `product_name`        VARCHAR(255) NOT NULL DEFAULT '' COMMENT '商品名称',
    `brand_name`          VARCHAR(128) DEFAULT NULL COMMENT '品牌名称',
    `branch_name`         VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '分仓/门店',
    `available_stock`     INT          NOT NULL DEFAULT 0 COMMENT '剩余可售库存（-1 为来源系统特殊值，按原值保留）',
    `south_return_stock`  INT          NOT NULL DEFAULT 0 COMMENT '华南客退仓可售',
    `east_return_stock`   INT          NOT NULL DEFAULT 0 COMMENT '华东客退仓可售',
    `batch_no`            VARCHAR(48)  NOT NULL COMMENT '导入批次号',
    `imported_at`         DATETIME     NOT NULL COMMENT '导入时间',
    `imported_by`         VARCHAR(64)  NOT NULL COMMENT '导入人',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_barcode_branch` (`barcode`, `branch_name`),
    KEY `idx_barcode` (`barcode`),
    KEY `idx_brand_name` (`brand_name`),
    KEY `idx_branch_name` (`branch_name`),
    KEY `idx_available_stock` (`available_stock`),
    KEY `idx_batch_no` (`batch_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='云仓库存（常态剩余可售库存）';
