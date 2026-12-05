-- 个人中心：用户头像存储 key（本地/对象存储 key，展示时经 FileStorageService.resolveUrl 解析）
ALTER TABLE `sys_user` ADD COLUMN `avatar` VARCHAR(500) NULL COMMENT '头像存储key' AFTER `email`;
