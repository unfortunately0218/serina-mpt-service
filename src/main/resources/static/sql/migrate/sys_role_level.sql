-- 角色身份等级：0 最高，数字越大权限越小
ALTER TABLE `sys_role`
    ADD COLUMN `role_level` INT NOT NULL DEFAULT 10 COMMENT '身份等级：0最高，数字越大权限越小' AFTER `role_code`;

-- 超级管理员保持最高等级
UPDATE `sys_role` SET `role_level` = 0 WHERE `role_code` = 'ROLE_ADMIN';

-- 新权限：商品查询、品牌查询/编辑/删除（启动时 AppInitConfig 也会按 code 幂等补录并授权管理员）
INSERT INTO `sys_permission`(`parent_id`, `name`, `code`, `type`, `path`, `status`)
SELECT p.id, '查询商品', 'product:list:view', 2, NULL, 1
FROM `sys_permission` p WHERE p.code = 'product:list'
  AND NOT EXISTS (SELECT 1 FROM `sys_permission` x WHERE x.code = 'product:list:view');

INSERT INTO `sys_permission`(`parent_id`, `name`, `code`, `type`, `path`, `status`)
SELECT p.id, '查询品牌', 'product:brand:view', 2, NULL, 1
FROM `sys_permission` p WHERE p.code = 'product:brand'
  AND NOT EXISTS (SELECT 1 FROM `sys_permission` x WHERE x.code = 'product:brand:view');

INSERT INTO `sys_permission`(`parent_id`, `name`, `code`, `type`, `path`, `status`)
SELECT p.id, '编辑品牌', 'product:brand:edit', 2, NULL, 1
FROM `sys_permission` p WHERE p.code = 'product:brand'
  AND NOT EXISTS (SELECT 1 FROM `sys_permission` x WHERE x.code = 'product:brand:edit');

INSERT INTO `sys_permission`(`parent_id`, `name`, `code`, `type`, `path`, `status`)
SELECT p.id, '删除品牌', 'product:brand:delete', 2, NULL, 1
FROM `sys_permission` p WHERE p.code = 'product:brand'
  AND NOT EXISTS (SELECT 1 FROM `sys_permission` x WHERE x.code = 'product:brand:delete');