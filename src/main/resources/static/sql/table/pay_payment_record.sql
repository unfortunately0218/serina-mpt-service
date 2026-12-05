CREATE TABLE IF NOT EXISTS `pay_payment_record` (
    `id` bigint NOT NULL AUTO_INCREMENT,
    `order_no` varchar(32) NOT NULL COMMENT '订单号',
    `channel` varchar(16) NOT NULL COMMENT '支付通道 alipay/wechat/mock',
    `transaction_no` varchar(64) NOT NULL COMMENT '渠道侧交易号',
    `amount` decimal(10,2) NOT NULL DEFAULT 0.00 COMMENT '支付金额(元)',
    `status` varchar(16) NOT NULL DEFAULT 'FAILED' COMMENT 'SUCCESS/CLOSED/FAILED/REFUND',
    `notify_raw` text COMMENT '回调原始报文',
    `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
    `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_order_no` (`order_no`),
    UNIQUE KEY `uk_channel_txn` (`channel`, `transaction_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='支付流水表';
