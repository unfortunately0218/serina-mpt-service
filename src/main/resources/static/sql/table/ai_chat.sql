CREATE TABLE IF NOT EXISTS `ai_chat_message` (
    `id` bigint NOT NULL AUTO_INCREMENT,
    `user_id` bigint NOT NULL COMMENT '所属用户',
    `role` varchar(16) NOT NULL COMMENT '角色：user / assistant',
    `content` longtext COMMENT '消息正文（Markdown）',
    `reasoning` longtext COMMENT '深度思考过程',
    `search_info` text COMMENT '过程 JSON：{search:[{type,query,title,url}],tools:[...],artifacts:[{uri,type,name,title,mimeType,size}]}',
    `attachments` text COMMENT '附件 JSON：[{key,name,size,type,kind}]',
    `status` varchar(16) NOT NULL DEFAULT 'done' COMMENT 'done / stopped / error',
    `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '软删除（0 正常，1 用户清空或编辑重发废弃）',
    `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
    `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_user_deleted_id` (`user_id`, `deleted`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 助手聊天消息';

CREATE TABLE IF NOT EXISTS `ai_chat_preference` (
    `user_id` bigint NOT NULL COMMENT '用户ID',
    `thinking` tinyint NOT NULL DEFAULT 0 COMMENT '深度思考开关',
    `web_search` tinyint NOT NULL DEFAULT 0 COMMENT '联网搜索开关',
    `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 助手开关偏好';
