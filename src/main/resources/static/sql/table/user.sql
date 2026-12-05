CREATE TABLE IF NOT EXISTS `sys_user` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `username` VARCHAR(50) NOT NULL UNIQUE COMMENT '用户名',
    `password` VARCHAR(100) NOT NULL COMMENT '加密密码',
    `nickname` VARCHAR(50) COMMENT '昵称',
    `phone` VARCHAR(20) COMMENT '手机号',
    `email` VARCHAR(50) COMMENT '邮箱',
    `avatar` VARCHAR(500) NULL COMMENT '头像存储key',
    `enabled` TINYINT(1) DEFAULT 1 COMMENT '是否启用',
    `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
    `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) COMMENT '用户表';

CREATE TABLE IF NOT EXISTS `sys_role` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `role_name` VARCHAR(50) NOT NULL UNIQUE COMMENT '角色名（如ADMIN/USER）',
    `role_code` VARCHAR(50) NOT NULL UNIQUE COMMENT '角色标识（ROLE_ 前缀，大写）',
    `role_level` INT NOT NULL DEFAULT 10 COMMENT '身份等级：0最高，数字越大权限越小',
    `description` VARCHAR(100) COMMENT '描述'
) COMMENT '角色表';

CREATE TABLE IF NOT EXISTS `sys_user_role` (
    `user_id` BIGINT NOT NULL,
    `role_id` BIGINT NOT NULL,
    PRIMARY KEY (`user_id`, `role_id`),
    FOREIGN KEY (`user_id`) REFERENCES `sys_user`(`id`),
    FOREIGN KEY (`role_id`) REFERENCES `sys_role`(`id`)
) COMMENT '用户角色关联表';

CREATE TABLE IF NOT EXISTS `sys_permission` (
    `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
    `parent_id` BIGINT DEFAULT 0 COMMENT '父权限ID',
    `name` VARCHAR(50) NOT NULL COMMENT '权限名称',
    `code` VARCHAR(100) NOT NULL UNIQUE COMMENT '权限标识',
    `type` TINYINT COMMENT '类型：1菜单 2按钮',
    `path` VARCHAR(100) COMMENT '路由地址',
    `status` TINYINT(1) DEFAULT 1 COMMENT '状态'
) COMMENT '权限表';

CREATE TABLE IF NOT EXISTS `sys_role_permission` (
    `role_id` BIGINT NOT NULL,
    `permission_id` BIGINT NOT NULL,
    PRIMARY KEY (`role_id`, `permission_id`),
    FOREIGN KEY (`role_id`) REFERENCES `sys_role`(`id`),
    FOREIGN KEY (`permission_id`) REFERENCES `sys_permission`(`id`)
) COMMENT '角色权限关联表';

-- 初始化管理员角色
INSERT IGNORE INTO `sys_role`(`role_name`, `role_code`, `role_level`, `description`) VALUES ('管理员', 'ROLE_ADMIN', 0, '后台管理员');
INSERT IGNORE INTO `sys_role`(`role_name`, `role_code`, `role_level`, `description`) VALUES ('普通用户', 'ROLE_USER', 100, '前台用户');