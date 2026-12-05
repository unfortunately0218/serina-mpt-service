-- 2026-10-24 商品ID/SPU-ID/SKU-ID 字段迁移（生产库 mpts 请先备份再执行）
-- 说明：
--   1. product.spu_id 存 SPU-ID（P_SPU，款级）
--   2. product_sku.product_code 存商品ID（MID，货号级）
--   3. product_sku.sku_id 存 SKU-ID（尺码ID）
--   4. 历史 SKU-ID 无数据源，需重新导入「常态商品运营-导出尺码」Excel 后补齐；
--      SPU-ID 与 SKU 的商品ID 可从 compass_sku_sales 回填。
-- 执行前可先检查字段是否已存在：
--   SHOW COLUMNS FROM product LIKE 'spu_id';
--   SHOW COLUMNS FROM product_sku LIKE 'product_code';

ALTER TABLE product
    ADD COLUMN spu_id VARCHAR(64) NULL COMMENT 'SPU-ID(P_SPU)' AFTER product_code;

ALTER TABLE product_sku
    ADD COLUMN product_code VARCHAR(64) NULL COMMENT '商品ID(MID，货号级)' AFTER msn,
    ADD COLUMN sku_id VARCHAR(64) NULL COMMENT 'SKU-ID(尺码ID)' AFTER product_code;

-- 回填商品 SPU-ID（compass_sku_sales.msn 存的是款号）
UPDATE product p
JOIN (
    SELECT msn AS osn, MAX(spu_id) AS spu_id
    FROM compass_sku_sales
    WHERE spu_id IS NOT NULL AND spu_id <> ''
    GROUP BY msn
) c ON c.osn COLLATE utf8mb4_general_ci = p.osn
SET p.spu_id = c.spu_id
WHERE p.spu_id IS NULL OR p.spu_id = '';

-- 回填 SKU 的商品ID（compass_sku_sales.osn 存的是货号，msn 存的是款号）
UPDATE product_sku s
JOIN (
    SELECT osn AS msn, msn AS osn, MAX(product_id) AS product_id
    FROM compass_sku_sales
    WHERE product_id IS NOT NULL AND product_id <> ''
    GROUP BY osn, msn
) c ON c.osn COLLATE utf8mb4_general_ci = s.osn
   AND c.msn COLLATE utf8mb4_general_ci = s.msn
SET s.product_code = c.product_id
WHERE s.product_code IS NULL OR s.product_code = '';

-- 兜底：历史导入时商品ID曾按款记在 product.product_code（首个货号的商品ID）
UPDATE product_sku s
JOIN product p ON p.osn = s.osn AND p.msn = s.msn
SET s.product_code = p.product_code
WHERE (s.product_code IS NULL OR s.product_code = '') AND p.product_code <> '';
