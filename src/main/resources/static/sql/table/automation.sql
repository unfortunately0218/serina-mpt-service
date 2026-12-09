-- 自动化流程：脚本、公共脚本库、分享、定时任务、运行记录
-- 所有语句幂等，可重复执行。

CREATE TABLE IF NOT EXISTS `automation_library` (
  `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  `name`        VARCHAR(128) NOT NULL COMMENT '公共脚本库名称',
  `description` VARCHAR(500) NOT NULL DEFAULT '' COMMENT '说明',
  `owner`       VARCHAR(64)  NOT NULL COMMENT '创建人账号',
  `is_public`   TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '1-公开（当前仅支持公开库）',
  `create_time` DATETIME     DEFAULT CURRENT_TIMESTAMP,
  `update_time` DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_owner` (`owner`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='自动化公共脚本库';

CREATE TABLE IF NOT EXISTS `automation_script` (
  `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  `name`          VARCHAR(128) NOT NULL COMMENT '脚本名称',
  `description`   VARCHAR(500) NOT NULL DEFAULT '' COMMENT '说明',
  `script_type`   VARCHAR(16)  NOT NULL DEFAULT 'FLOW' COMMENT 'FLOW-流程 / JS-脚本',
  `owner`         VARCHAR(64)  NOT NULL COMMENT '归属人账号（私有脚本库隔离依据）',
  `visibility`    VARCHAR(16)  NOT NULL DEFAULT 'PRIVATE' COMMENT 'PRIVATE-私有 / PUBLIC-公共库脚本',
  `library_id`    BIGINT       DEFAULT NULL COMMENT '所属公共脚本库，空为个人脚本库',
  `flow_json`     MEDIUMTEXT   COMMENT '流程定义 JSON（nodes/start）',
  `js_code`       MEDIUMTEXT   COMMENT 'JS 脚本代码',
  `inputs_json`   MEDIUMTEXT   COMMENT '运行时输入参数定义 JSON',
  `tags`          VARCHAR(255) NOT NULL DEFAULT '' COMMENT '标签，逗号分隔',
  `from_share_id` BIGINT       DEFAULT NULL COMMENT '来源分享ID',
  `create_time`   DATETIME     DEFAULT CURRENT_TIMESTAMP,
  `update_time`   DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_owner` (`owner`),
  KEY `idx_visibility` (`visibility`),
  KEY `idx_library` (`library_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='自动化脚本';

CREATE TABLE IF NOT EXISTS `automation_share` (
  `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  `share_type`    VARCHAR(16)  NOT NULL DEFAULT 'SCRIPT' COMMENT 'SCRIPT-脚本 / SCHEDULE-定时任务',
  `script_id`     BIGINT       NOT NULL COMMENT '被分享脚本ID',
  `script_name`   VARCHAR(128) NOT NULL DEFAULT '' COMMENT '被分享脚本名称（快照）',
  `from_user`     VARCHAR(64)  NOT NULL COMMENT '分享人',
  `to_user`       VARCHAR(64)  NOT NULL COMMENT '接收人',
  `message`       VARCHAR(500) NOT NULL DEFAULT '' COMMENT '分享留言',
  `schedule_json` MEDIUMTEXT   COMMENT '分享定时任务时的 cron/参数快照',
  `status`        VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/ACCEPTED/REJECTED',
  `create_time`   DATETIME     DEFAULT CURRENT_TIMESTAMP,
  `handle_time`   DATETIME     DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_to_user` (`to_user`, `status`),
  KEY `idx_script` (`script_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='自动化脚本/任务分享';

CREATE TABLE IF NOT EXISTS `automation_schedule` (
  `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  `name`        VARCHAR(128) NOT NULL COMMENT '任务名称',
  `script_id`   BIGINT       NOT NULL COMMENT '执行脚本ID',
  `owner`       VARCHAR(64)  NOT NULL COMMENT '归属人账号',
  `cron`        VARCHAR(64)  NOT NULL COMMENT 'cron 表达式（秒 分 时 日 月 周）',
  `enabled`     TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '1-启用 0-停用',
  `params_json` MEDIUMTEXT   COMMENT '运行时输入参数 JSON',
  `last_run_at` DATETIME     DEFAULT NULL,
  `last_status` VARCHAR(16)  DEFAULT NULL COMMENT 'SUCCESS/FAILED',
  `last_error`  VARCHAR(500) DEFAULT NULL,
  `create_time` DATETIME     DEFAULT CURRENT_TIMESTAMP,
  `update_time` DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_owner` (`owner`),
  KEY `idx_script` (`script_id`),
  KEY `idx_enabled` (`enabled`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='自动化定时任务';

CREATE TABLE IF NOT EXISTS `automation_run_log` (
  `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  `script_id`     BIGINT       NOT NULL COMMENT '脚本ID',
  `script_name`   VARCHAR(128) NOT NULL DEFAULT '' COMMENT '脚本名称快照',
  `schedule_id`   BIGINT       DEFAULT NULL COMMENT '定时任务ID，手动执行时为空',
  `owner`         VARCHAR(64)  NOT NULL COMMENT '触发人/任务归属人',
  `trigger_type`  VARCHAR(16)  NOT NULL DEFAULT 'MANUAL' COMMENT 'MANUAL/SCHEDULE',
  `status`        VARCHAR(16)  NOT NULL DEFAULT 'RUNNING' COMMENT 'RUNNING/SUCCESS/FAILED',
  `input_json`    MEDIUMTEXT   COMMENT '运行时输入参数',
  `output_json`   MEDIUMTEXT   COMMENT '执行输出',
  `error_message` VARCHAR(1000) DEFAULT NULL COMMENT '失败原因',
  `started_at`    DATETIME     DEFAULT NULL,
  `finished_at`   DATETIME     DEFAULT NULL,
  `duration_ms`   BIGINT       DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_owner_start` (`owner`, `started_at`),
  KEY `idx_script` (`script_id`),
  KEY `idx_schedule` (`schedule_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='自动化运行记录';
