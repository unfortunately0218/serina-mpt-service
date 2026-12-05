package com.soofashion.mpts.module.order.constant

/**
 * 订单状态码与 Redis key 常量
 */
object OrderConstants {
    /** 待支付 */
    const val STATUS_PENDING_PAY = 10

    /** 待发货(已付) */
    const val STATUS_PENDING_SHIP = 20

    /** 待收货(已发货) */
    const val STATUS_PENDING_RECEIVE = 30

    /** 已完成 */
    const val STATUS_COMPLETED = 40

    /** 已取消 */
    const val STATUS_CANCELED = 50

    /** 已关闭(支付后退款/关闭) */
    const val STATUS_CLOSED = 60

    /** 订单超时(待支付时长)配置 key */
    const val CONFIG_PAY_TIMEOUT_MINUTES = "order.pay.timeout.minutes"

    /** 默认超时时长(分钟) */
    const val DEFAULT_TIMEOUT_MINUTES = 30L

    /** 库存锁前缀 lock:stock:sku:{skuId} */
    const val LOCK_STOCK_PREFIX = "lock:stock:sku:"

    /** 订单状态锁前缀 lock:order:{orderNo} */
    const val LOCK_ORDER_PREFIX = "lock:order:"

    /** 幂等 key 前缀 order:idemp:{buyerUserId}:{idempotencyKey} */
    const val IDEMP_PREFIX = "order:idemp:"

    /** 超时 key 前缀 order:timeout:{orderNo}（db10 的 keyevent 过期通道监听） */
    const val TIMEOUT_PREFIX = "order:timeout:"

    /** 按日订单号序列前缀 order:seq:yyyyMMdd */
    const val SEQ_PREFIX = "order:seq:"
}
