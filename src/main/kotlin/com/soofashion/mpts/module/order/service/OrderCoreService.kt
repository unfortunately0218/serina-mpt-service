package com.soofashion.mpts.module.order.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.order.constant.OrderConstants
import com.soofashion.mpts.module.order.dao.BizOrderItemMapper
import com.soofashion.mpts.module.order.dao.BizOrderLogMapper
import com.soofashion.mpts.module.order.dao.BizOrderMapper
import com.soofashion.mpts.module.order.dto.PlaceOrderDTO
import com.soofashion.mpts.module.order.entity.BizOrderEntity
import com.soofashion.mpts.module.order.entity.BizOrderItemEntity
import com.soofashion.mpts.module.order.entity.BizOrderLogEntity
import com.soofashion.mpts.module.order.vo.OrderDetailVO
import com.soofashion.mpts.module.product.dao.ProductImageMapper
import com.soofashion.mpts.module.product.dao.ProductMapper
import com.soofashion.mpts.module.product.dao.ProductSkuMapper
import com.soofashion.mpts.module.product.entity.ProductImageEntity
import com.soofashion.mpts.module.product.entity.ProductEntity
import com.soofashion.mpts.module.product.entity.ProductSkuEntity
import com.soofashion.mpts.module.system.service.SysConfigService
import org.slf4j.LoggerFactory
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.time.Duration
import java.time.LocalDateTime

/**
 * 订单核心服务
 *
 * 负责：下单(校验/价格快照/Redis库存锁/条件锁定库存/幂等)、状态机流转、
 * 超时自动取消(DB 定时扫描兜底)、买卖家分页与详情。
 *
 * 并发与一致性：
 * - 下单：按 skuId 排序依次加库存锁，锁内用条件更新锁定 locked_stock（防超卖），事务提交后才释放锁；
 * - 所有状态变更：加订单锁 + 条件更新（where status=期望前置态），保证幂等、禁止非法跳转；
 * - 幂等：DB 唯一键 uk_buyer_idem(buyer_user_id,idempotency_key) + Redis 快速去重。
 */
@Service
class OrderCoreService(
    private val orderMapper: BizOrderMapper,
    private val orderItemMapper: BizOrderItemMapper,
    private val orderLogMapper: BizOrderLogMapper,
    private val productSkuMapper: ProductSkuMapper,
    private val productMapper: ProductMapper,
    private val productImageMapper: ProductImageMapper,
    private val redisLockService: RedisLockService,
    private val orderNoGenerator: OrderNoGenerator,
    private val stringRedisTemplate: StringRedisTemplate,
    private val sysConfigService: SysConfigService,
    txManager: PlatformTransactionManager
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val tx = TransactionTemplate(txManager)

    // ====================== 下单 ======================

    /**
     * 下单
     */
    fun place(
        buyerUserId: Long,
        buyerUsername: String?,
        dto: PlaceOrderDTO
    ): BizOrderEntity {
        if (dto.items.isEmpty()) throw IllegalArgumentException("下单商品不能为空")
        if (dto.receiverName.isBlank()) throw IllegalArgumentException("收货人姓名不能为空")
        if (dto.receiverPhone.isBlank()) throw IllegalArgumentException("收货人手机号不能为空")
        if (dto.receiverAddress.isBlank()) throw IllegalArgumentException("收货地址不能为空")
        if (dto.idempotencyKey.isBlank()) throw IllegalArgumentException("幂等号(idempotencyKey)不能为空")

        // 1) DB 幂等：同一买家+同一幂等号直接返回原订单，不重复扣库存
        val exist = findByBuyerIdemp(buyerUserId, dto.idempotencyKey)
        if (exist != null) return exist

        // 2) Redis 幂等快速去重（防止并发重复提交穿透到 DB）
        val idemKey = OrderConstants.IDEMP_PREFIX + buyerUserId + ":" + dto.idempotencyKey
        val idemOk = stringRedisTemplate.opsForValue()
            .setIfAbsent(idemKey, "1", Duration.ofHours(24))
        if (idemOk != true) {
            val again = findByBuyerIdemp(buyerUserId, dto.idempotencyKey)
            if (again != null) return again
            throw IllegalStateException("请勿重复提交")
        }

        return try {
            // 3) 聚合同 SKU 数量，并完成商品/SKU/价格校验与快照
            val aggregated = aggregateAndValidate(dto)

            // 4) 按 skuId 排序依次加库存锁，锁内事务写库，提交后释放锁
            val lockKeys = aggregated.keys.sorted().map { OrderConstants.LOCK_STOCK_PREFIX + it }
            val order = redisLockService.withLocks(lockKeys) {
                tx.execute {
                    doPlaceInTx(buyerUserId, buyerUsername, dto, aggregated)
                }!!
            }

            // 5) 写入超时 key（双保险之一：keyspace 过期通知）
            val timeoutMinutes = getTimeoutMinutes()
            stringRedisTemplate.opsForValue().set(
                OrderConstants.TIMEOUT_PREFIX + order.orderNo,
                "1",
                Duration.ofMinutes(timeoutMinutes)
            )
            order
        } catch (e: Exception) {
            // 失败：清掉本次幂等 key，允许客户端用同一幂等号重试
            stringRedisTemplate.delete(idemKey)
            throw e
        }
    }

    private fun findByBuyerIdemp(buyerUserId: Long, idempotencyKey: String): BizOrderEntity? {
        return orderMapper.selectOne(
            QueryWrapper<BizOrderEntity>()
                .eq("buyer_user_id", buyerUserId)
                .eq("idempotency_key", idempotencyKey)
        )
    }

    /**
     * 聚合同 SKU 数量，并校验 SKU/商品有效，返回 skuId -> 总数量（不写库）
     */
    private fun aggregateAndValidate(dto: PlaceOrderDTO): Map<Long, Int> {
        val map = LinkedHashMap<Long, Int>()
        dto.items.forEach {
            if (it.skuId <= 0) throw IllegalArgumentException("SKU不存在")
            if (it.quantity <= 0) throw IllegalArgumentException("下单数量必须大于0")
            map[it.skuId] = (map[it.skuId] ?: 0) + it.quantity
        }
        // 校验每个 SKU 及其所属商品
        map.keys.forEach { skuId ->
            val sku = productSkuMapper.selectById(skuId)
                ?: throw IllegalArgumentException("商品不存在：SKU#$skuId")
            if (sku.status != 1) throw IllegalArgumentException("商品已下架：${sku.barcode}")
            val product = productMapper.selectOne(
                QueryWrapper<ProductEntity>().eq("osn", sku.osn)
            ) ?: throw IllegalArgumentException("商品不存在：${sku.osn}")
            if (product.status != 1) throw IllegalArgumentException("商品已下架：${product.name}")
        }
        return map
    }

    /**
     * 事务内：条件锁定库存 + 生成订单/明细/日志
     */
    private fun doPlaceInTx(
        buyerUserId: Long,
        buyerUsername: String?,
        dto: PlaceOrderDTO,
        aggregated: Map<Long, Int>
    ): BizOrderEntity {
        // 条件锁定库存：locked_stock += qty，要求 locked_stock+qty <= stock，否则库存不足
        aggregated.forEach { (skuId, qty) ->
            val rows = productSkuMapper.update(
                null,
                UpdateWrapper<ProductSkuEntity>()
                    .eq("id", skuId)
                    .apply("locked_stock + {0} <= stock", qty)
                    .setSql("locked_stock = locked_stock + $qty")
            )
            if (rows == 0) throw IllegalStateException("库存不足：SKU#$skuId")
        }

        val orderNo = orderNoGenerator.next()
        val now = LocalDateTime.now()

        // 构建明细快照
        val items = aggregated.map { (skuId, qty) ->
            val sku = productSkuMapper.selectById(skuId)!!
            val product = productMapper.selectOne(QueryWrapper<ProductEntity>().eq("osn", sku.osn))!!
            val listImage = productImageMapper.selectOne(
                QueryWrapper<ProductImageEntity>()
                    .eq("osn", sku.osn)
                    .eq("image_type", ProductImageEntity.ImageType.LIST.value)
                    .orderByAsc("position")
                    .last("limit 1")
            )
            val unitPrice = sku.salePrice
            val subtotal = unitPrice.multiply(BigDecimal(qty))
            BizOrderItemEntity(
                orderNo = orderNo,
                skuId = skuId,
                productId = product.id ?: 0L,
                osn = sku.osn,
                msn = sku.msn,
                barcode = sku.barcode,
                color = sku.color,
                size = sku.size,
                productName = product.name,
                productImage = listImage?.url,
                unitPrice = unitPrice,
                quantity = qty,
                subtotal = subtotal,
                createTime = now
            )
        }

        val totalAmount = items.fold(BigDecimal.ZERO) { acc, it -> acc.add(it.subtotal) }
        val freight = dto.freight ?: BigDecimal.ZERO
        val payAmount = totalAmount.add(freight)

        val order = BizOrderEntity(
            orderNo = orderNo,
            buyerUserId = buyerUserId,
            buyerUsername = buyerUsername,
            receiverName = dto.receiverName.trim(),
            receiverPhone = dto.receiverPhone.trim(),
            receiverAddress = dto.receiverAddress.trim(),
            totalAmount = totalAmount,
            freight = freight,
            payAmount = payAmount,
            status = OrderConstants.STATUS_PENDING_PAY,
            remark = dto.remark?.trim(),
            idempotencyKey = dto.idempotencyKey.trim(),
            createTime = now,
            updateTime = now
        )
        orderMapper.insert(order)
        items.forEach { orderItemMapper.insert(it) }
        writeLog(orderNo, "place", null, OrderConstants.STATUS_PENDING_PAY, buyerUsername, "下单")
        return order
    }

    // ====================== 买家动作 ======================

    /**
     * 买家取消订单（仅待支付 10 -> 50，释放锁定库存）
     */
    fun cancel(orderNo: String, buyerUserId: Long?, reason: String?, operator: String?) {
        val order = requireOrder(orderNo)
        if (buyerUserId != null && order.buyerUserId != buyerUserId) {
            throw IllegalArgumentException("无权操作该订单")
        }
        transitionWithOrderLock(orderNo, expectedFrom = null) { from ->
            if (from != OrderConstants.STATUS_PENDING_PAY) {
                throw IllegalStateException("当前状态不可取消")
            }
            val rows = orderMapper.update(
                null,
                UpdateWrapper<BizOrderEntity>()
                    .eq("order_no", orderNo)
                    .eq("status", OrderConstants.STATUS_PENDING_PAY)
                    .set("status", OrderConstants.STATUS_CANCELED)
                    .set("cancel_time", LocalDateTime.now())
                    .set("cancel_reason", reason?.takeIf { it.isNotBlank() } ?: "买家取消")
            )
            if (rows == 0) throw IllegalStateException("订单状态已变化")
            releaseLockedStock(orderNo)
            writeLog(orderNo, "cancel", OrderConstants.STATUS_PENDING_PAY,
                OrderConstants.STATUS_CANCELED, operator, reason ?: "买家取消")
        }
        stringRedisTemplate.delete(OrderConstants.TIMEOUT_PREFIX + orderNo)
    }

    /**
     * 买家确认收货（仅待收货 30 -> 40）
     */
    fun confirmReceive(orderNo: String, buyerUserId: Long?) {
        val order = requireOrder(orderNo)
        if (buyerUserId != null && order.buyerUserId != buyerUserId) {
            throw IllegalArgumentException("无权操作该订单")
        }
        transitionWithOrderLock(orderNo, expectedFrom = null) { from ->
            if (from != OrderConstants.STATUS_PENDING_RECEIVE) {
                throw IllegalStateException("仅待收货订单可确认收货")
            }
            val rows = orderMapper.update(
                null,
                UpdateWrapper<BizOrderEntity>()
                    .eq("order_no", orderNo)
                    .eq("status", OrderConstants.STATUS_PENDING_RECEIVE)
                    .set("status", OrderConstants.STATUS_COMPLETED)
                    .set("confirm_time", LocalDateTime.now())
            )
            if (rows == 0) throw IllegalStateException("订单状态已变化")
            writeLog(orderNo, "confirm", OrderConstants.STATUS_PENDING_RECEIVE,
                OrderConstants.STATUS_COMPLETED, order.buyerUsername, "确认收货")
        }
    }

    // ====================== 超时自动取消（双保险） ======================

    /**
     * 超时自动取消（keyspace 过期通知 + 定时扫描都会走到这里）。
     * 幂等：非待支付状态直接忽略。
     */
    fun autoCancel(orderNo: String) {
        val order = orderMapper.selectOne(
            QueryWrapper<BizOrderEntity>().eq("order_no", orderNo)
        ) ?: return
        if (order.status != OrderConstants.STATUS_PENDING_PAY) return

        transitionWithOrderLock(orderNo, expectedFrom = null) { from ->
            if (from != OrderConstants.STATUS_PENDING_PAY) return@transitionWithOrderLock
            val rows = orderMapper.update(
                null,
                UpdateWrapper<BizOrderEntity>()
                    .eq("order_no", orderNo)
                    .eq("status", OrderConstants.STATUS_PENDING_PAY)
                    .set("status", OrderConstants.STATUS_CANCELED)
                    .set("cancel_time", LocalDateTime.now())
                    .set("cancel_reason", "支付超时自动取消")
            )
            if (rows == 0) return@transitionWithOrderLock
            releaseLockedStock(orderNo)
            writeLog(orderNo, "timeout_cancel", OrderConstants.STATUS_PENDING_PAY,
                OrderConstants.STATUS_CANCELED, "system", "支付超时自动取消")
        }
        stringRedisTemplate.delete(OrderConstants.TIMEOUT_PREFIX + orderNo)
    }

    /**
     * 定时扫描兜底：每分钟扫 status=10 且创建时间早于 now-超时 的订单。
     */
    @Scheduled(fixedRate = 60_000L, initialDelay = 60_000L)
    fun scanTimeoutOrders() {
        val timeoutMinutes = getTimeoutMinutes()
        val deadline = LocalDateTime.now().minusMinutes(timeoutMinutes)
        val overdue = orderMapper.selectList(
            QueryWrapper<BizOrderEntity>()
                .eq("status", OrderConstants.STATUS_PENDING_PAY)
                .lt("create_time", deadline)
        )
        overdue.forEach { order ->
            runCatching { autoCancel(order.orderNo) }
                .onFailure { e -> log.warn("兜底超时取消失败：{}，{}", order.orderNo, e.message) }
        }
    }

    // ====================== 管理端动作 ======================

    /**
     * 发货（待支付已付 20 -> 30），并扣减 stock 与 locked_stock
     */
    fun ship(orderNo: String, shipCompany: String, shipTrackingNo: String, operator: String?) {
        if (shipCompany.isBlank() || shipTrackingNo.isBlank()) {
            throw IllegalArgumentException("物流公司与物流单号不能为空")
        }
        requireOrder(orderNo)
        transitionWithOrderLock(orderNo, expectedFrom = null) { from ->
            if (from != OrderConstants.STATUS_PENDING_SHIP) {
                throw IllegalStateException("仅待发货订单可发货")
            }
            val rows = orderMapper.update(
                null,
                UpdateWrapper<BizOrderEntity>()
                    .eq("order_no", orderNo)
                    .eq("status", OrderConstants.STATUS_PENDING_SHIP)
                    .set("status", OrderConstants.STATUS_PENDING_RECEIVE)
                    .set("ship_company", shipCompany.trim())
                    .set("ship_tracking_no", shipTrackingNo.trim())
                    .set("ship_time", LocalDateTime.now())
            )
            if (rows == 0) throw IllegalStateException("订单状态已变化")
            // 发货扣减：stock -= qty 且 locked_stock -= qty
            listItems(orderNo).forEach { item ->
                val stockRows = productSkuMapper.update(
                    null,
                    UpdateWrapper<ProductSkuEntity>()
                        .eq("id", item.skuId)
                        .apply("stock >= {0} and locked_stock >= {0}", item.quantity)
                        .setSql("stock = stock - ${item.quantity}, locked_stock = locked_stock - ${item.quantity}")
                )
                if (stockRows == 0) throw IllegalStateException("发货扣减库存失败：SKU#${item.skuId}")
            }
            writeLog(orderNo, "ship", OrderConstants.STATUS_PENDING_SHIP,
                OrderConstants.STATUS_PENDING_RECEIVE, operator, "发货 $shipCompany/$shipTrackingNo")
        }
    }

    /**
     * 关闭（已支付后的关闭：20/30 -> 60）。
     * 20 待发货关闭需释放锁定库存；30 待收货已发货不再动库存（退款另行处理）。
     */
    fun close(orderNo: String, closeReason: String?, operator: String?) {
        requireOrder(orderNo)
        transitionWithOrderLock(orderNo, expectedFrom = null) { from ->
            if (from != OrderConstants.STATUS_PENDING_SHIP && from != OrderConstants.STATUS_PENDING_RECEIVE) {
                throw IllegalStateException("仅已支付订单可关闭（待支付请走取消）")
            }
            val rows = orderMapper.update(
                null,
                UpdateWrapper<BizOrderEntity>()
                    .eq("order_no", orderNo)
                    .`and` { w ->
                        w.eq("status", OrderConstants.STATUS_PENDING_SHIP)
                            .or().eq("status", OrderConstants.STATUS_PENDING_RECEIVE)
                    }
                    .set("status", OrderConstants.STATUS_CLOSED)
                    .set("close_time", LocalDateTime.now())
                    .set("close_reason", closeReason?.takeIf { it.isNotBlank() } ?: "订单关闭")
            )
            if (rows == 0) throw IllegalStateException("订单状态已变化")
            if (from == OrderConstants.STATUS_PENDING_SHIP) {
                releaseLockedStock(orderNo)
            }
            writeLog(orderNo, "close", from, OrderConstants.STATUS_CLOSED, operator, closeReason ?: "订单关闭")
        }
    }

    /**
     * 修改备注
     */
    fun updateRemark(orderNo: String, remark: String?) {
        requireOrder(orderNo)
        orderMapper.update(
            null,
            UpdateWrapper<BizOrderEntity>()
                .eq("order_no", orderNo)
                .set("remark", remark?.takeIf { it.isNotBlank() })
        )
    }

    // ====================== 查询 ======================

    /**
     * 我的订单（买家分页）
     */
    fun pageMine(
        buyerUserId: Long,
        pageNum: Long,
        pageSize: Long,
        status: Int?
    ): Page<BizOrderEntity> {
        val wrapper = QueryWrapper<BizOrderEntity>()
            .eq("buyer_user_id", buyerUserId)
            .eq(status != null, "status", status)
            .orderByDesc("id")
        return orderMapper.selectPage(Page(pageNum, pageSize), wrapper)
    }

    /**
     * 管理端分页
     */
    fun adminPage(
        pageNum: Long,
        pageSize: Long,
        orderNo: String?,
        status: Int?,
        buyerUsername: String?,
        payChannel: String?,
        startTime: LocalDateTime?,
        endTime: LocalDateTime?
    ): Page<BizOrderEntity> {
        val wrapper = QueryWrapper<BizOrderEntity>()
            .like(!orderNo.isNullOrBlank(), "order_no", orderNo?.trim())
            .eq(status != null, "status", status)
            .like(!buyerUsername.isNullOrBlank(), "buyer_username", buyerUsername?.trim())
            .eq(!payChannel.isNullOrBlank(), "pay_channel", payChannel?.trim())
            .ge(startTime != null, "create_time", startTime)
            .le(endTime != null, "create_time", endTime)
            .orderByDesc("id")
        return orderMapper.selectPage(Page(pageNum, pageSize), wrapper)
    }

    /**
     * 订单详情（含明细、日志）
     */
    fun detail(orderNo: String): OrderDetailVO {
        val order = requireOrder(orderNo)
        return OrderDetailVO(
            order = order,
            items = listItems(orderNo),
            logs = listLogs(orderNo)
        )
    }

    // ====================== 配置 ======================

    /**
     * 读取待支付超时时长（分钟）。统一走 SysConfigService.getValue（不拼 SysConfig 的 wrapper）。
     */
    fun getTimeoutMinutes(): Long =
        sysConfigService
            .getValue(OrderConstants.CONFIG_PAY_TIMEOUT_MINUTES, OrderConstants.DEFAULT_TIMEOUT_MINUTES.toString())
            .toLongOrNull() ?: OrderConstants.DEFAULT_TIMEOUT_MINUTES

    /**
     * 保存超时时长。复用 SysConfigService.setValue（其内部正确处理 sys_config 更新），再 refreshCache。
     */
    fun updateTimeoutMinutes(value: Long) {
        if (value <= 0) throw IllegalArgumentException("超时时长必须大于0")
        sysConfigService.setValue(OrderConstants.CONFIG_PAY_TIMEOUT_MINUTES, value)
        sysConfigService.refreshCache(OrderConstants.CONFIG_PAY_TIMEOUT_MINUTES)
    }

    // ====================== 内部工具 ======================

    private fun requireOrder(orderNo: String): BizOrderEntity {
        return orderMapper.selectOne(
            QueryWrapper<BizOrderEntity>().eq("order_no", orderNo)
        ) ?: throw IllegalArgumentException("订单不存在：$orderNo")
    }

    private fun listItems(orderNo: String): List<BizOrderItemEntity> {
        return orderItemMapper.selectList(
            QueryWrapper<BizOrderItemEntity>().eq("order_no", orderNo).orderByAsc("id")
        )
    }

    private fun listLogs(orderNo: String): List<BizOrderLogEntity> {
        return orderLogMapper.selectList(
            QueryWrapper<BizOrderLogEntity>().eq("order_no", orderNo).orderByAsc("id")
        )
    }

    private fun writeLog(
        orderNo: String,
        action: String,
        from: Int?,
        to: Int?,
        operator: String?,
        detail: String?
    ) {
        orderLogMapper.insert(
            BizOrderLogEntity(
                orderNo = orderNo,
                action = action,
                fromStatus = from,
                toStatus = to,
                operator = operator,
                detail = detail,
                createTime = LocalDateTime.now()
            )
        )
    }

    /**
     * 在订单锁内执行状态变更：传入动作回调，回调入参为变更前的实时状态。
     */
    private fun transitionWithOrderLock(
        orderNo: String,
        expectedFrom: Int?,
        action: (from: Int) -> Unit
    ) {
        val key = OrderConstants.LOCK_ORDER_PREFIX + orderNo
        redisLockService.withLocks(listOf(key)) {
            tx.executeWithoutResult {
                val current = requireOrder(orderNo).status
                if (expectedFrom != null && current != expectedFrom) {
                    throw IllegalStateException("订单状态不允许该操作")
                }
                action(current)
            }
        }
    }

    /**
     * 释放锁定库存（取消/超时取消/待发货关闭时调用）
     */
    private fun releaseLockedStock(orderNo: String) {
        listItems(orderNo).forEach { item ->
            productSkuMapper.update(
                null,
                UpdateWrapper<ProductSkuEntity>()
                    .eq("id", item.skuId)
                    .apply("locked_stock >= {0}", item.quantity)
                    .setSql("locked_stock = locked_stock - ${item.quantity}")
            )
        }
    }
}
