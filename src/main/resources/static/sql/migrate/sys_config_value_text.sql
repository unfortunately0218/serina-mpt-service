-- 快速入口等 JSON 配置超过 varchar(500)，将配置值列扩展为 text
ALTER TABLE `sys_config`
    MODIFY COLUMN `config_value` text COMMENT '配置值';
