-- 独占款 / 保留款
-- 独占：一个款全局只有一条记录（一个款只能有一个独占标签）
-- 保留：一个款可有多条（不同用户各一条），但同一用户对同一款只有一条
CREATE TABLE IF NOT EXISTS `product_exclusive`
(
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `osn`         VARCHAR(64) NOT NULL COMMENT '款号',
    `platform`    VARCHAR(32) NOT NULL COMMENT '平台名称（系统预设：唯品会/天猫/拼多多/爱库存）',
    `creator`     VARCHAR(64) NOT NULL COMMENT '设置人账号',
    `create_time` DATETIME             DEFAULT NULL COMMENT '创建时间',
    `update_time` DATETIME             DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_osn` (`osn`),
    KEY `idx_creator` (`creator`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  AUTO_INCREMENT = 1000000 COMMENT ='商品独占款';

CREATE TABLE IF NOT EXISTS `product_reserved`
(
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `osn`         VARCHAR(64) NOT NULL COMMENT '款号',
    `platform`    VARCHAR(32) NOT NULL COMMENT '平台名称（系统预设：唯品会/天猫/拼多多/爱库存）',
    `creator`     VARCHAR(64) NOT NULL COMMENT '设置人账号',
    `create_time` DATETIME             DEFAULT NULL COMMENT '创建时间',
    `update_time` DATETIME             DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_osn_creator` (`osn`, `creator`),
    KEY `idx_osn` (`osn`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  AUTO_INCREMENT = 1000000 COMMENT ='商品保留款';

-- 用户的独占/保留平台偏好：首次设置即锁定，之后只能用同一平台
CREATE TABLE IF NOT EXISTS `product_lock_platform_pref`
(
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `creator`     VARCHAR(64) NOT NULL COMMENT '账号',
    `platform`    VARCHAR(32) NOT NULL COMMENT '锁定的平台名称',
    `create_time` DATETIME             DEFAULT NULL COMMENT '创建时间',
    `update_time` DATETIME             DEFAULT NULL COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_creator` (`creator`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  AUTO_INCREMENT = 1000000 COMMENT ='独占保留平台偏好';
