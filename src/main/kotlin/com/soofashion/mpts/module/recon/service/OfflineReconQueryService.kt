package com.soofashion.mpts.module.recon.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.recon.dao.OfflineReconBatchMapper
import com.soofashion.mpts.module.recon.dao.OfflineReconOrderMapper
import com.soofashion.mpts.module.recon.dao.OfflineReconStoreMapper
import com.soofashion.mpts.module.recon.dto.ReconDetailPage
import com.soofashion.mpts.module.recon.dto.ReconPlatformStat
import com.soofashion.mpts.module.recon.dto.ReconStatusStat
import com.soofashion.mpts.module.recon.dto.ReconStoreConfigResponse
import com.soofashion.mpts.module.recon.dto.ReconStoreStat
import com.soofashion.mpts.module.recon.dto.ReconStoreUpdateRequest
import com.soofashion.mpts.module.recon.dto.ReconSummaryResponse
import com.soofashion.mpts.module.recon.dto.ReconTotals
import com.soofashion.mpts.module.recon.entity.OfflineReconBatchEntity
import com.soofashion.mpts.module.recon.entity.OfflineReconOrderEntity
import com.soofashion.mpts.module.recon.entity.OfflineReconStoreEntity
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.LocalDateTime

@Service
class OfflineReconQueryService(
    private val batchMapper: OfflineReconBatchMapper,
    private val orderMapper: OfflineReconOrderMapper,
    private val storeMapper: OfflineReconStoreMapper
) {

    fun batches(): List<OfflineReconBatchEntity> {
        return batchMapper.selectList(
            QueryWrapper<OfflineReconBatchEntity>().orderByDesc("period", "id")
        )
    }

    fun latestPeriod(): String? {
        return batchMapper.selectList(
            QueryWrapper<OfflineReconBatchEntity>()
                .select("period")
                .orderByDesc("period", "id")
                .last("LIMIT 1")
        ).firstOrNull()?.period
    }

    fun summary(period: String?): ReconSummaryResponse {
        val target = resolvePeriod(period)
        val batch = target?.let { findBatch(it) }
        val orders = if (target == null) emptyList() else listOrders(target)
        val storeConfigs = storeMapper.selectList(null).associateBy { it.storeName }
        return ReconSummaryResponse(
            period = target ?: "",
            batch = batch,
            totals = totals(orders),
            platforms = platformStats(orders),
            statuses = statusStats(orders),
            stores = storeStats(orders, storeConfigs)
                .sortedByDescending { it.commissionTotal }
        )
    }

    fun detail(
        period: String?,
        pageNum: Long,
        pageSize: Long,
        platform: String?,
        storeName: String?,
        sourceType: String?,
        refundStatus: String?,
        matchStatus: String?,
        keyword: String?
    ): ReconDetailPage {
        val target = resolvePeriod(period)
        if (target == null) return ReconDetailPage()

        fun wrapper(): QueryWrapper<OfflineReconOrderEntity> {
            val w = QueryWrapper<OfflineReconOrderEntity>().eq("period", target)
            if (!platform.isNullOrBlank()) w.eq("platform", platform)
            if (!storeName.isNullOrBlank()) w.eq("store_name", storeName)
            if (!sourceType.isNullOrBlank()) w.eq("source_type", sourceType)
            if (!refundStatus.isNullOrBlank()) w.eq("refund_status", refundStatus)
            if (!matchStatus.isNullOrBlank()) w.eq("match_status", matchStatus)
            if (!keyword.isNullOrBlank()) {
                val kw = keyword.trim()
                w.and { q ->
                    q.like("origin_order_no", kw)
                        .or().like("shop_order_no", kw)
                        .or().like("express_no", kw)
                        .or().like("store_name", kw)
                        .or().like("outbound_no", kw)
                }
            }
            return w
        }

        val page = orderMapper.selectPage(Page(pageNum, pageSize), wrapper().orderByAsc("id"))
        val all = orderMapper.selectList(wrapper())
        return ReconDetailPage(
            records = page.records,
            total = page.total,
            current = page.current,
            size = page.size,
            pages = page.pages,
            totals = totals(all)
        )
    }

    fun storeConfig(period: String?): ReconStoreConfigResponse {
        val target = resolvePeriod(period)
        val orders = if (target == null) emptyList() else listOrders(target)
        val configs = storeMapper.selectList(QueryWrapper<OfflineReconStoreEntity>().orderByAsc("store_name"))
        val stats = storeStats(orders, configs.associateBy { it.storeName })
        return ReconStoreConfigResponse(stores = configs, stats = stats.sortedByDescending { it.commissionTotal })
    }

    @Transactional
    fun updateStore(request: ReconStoreUpdateRequest): OfflineReconStoreEntity {
        val id = request.id ?: throw IllegalArgumentException("缺少门店ID")
        val store = storeMapper.selectById(id) ?: throw IllegalArgumentException("门店配置不存在")
        val rate = request.commissionRate ?: store.commissionRate
        if (rate < BigDecimal.ZERO || rate > BigDecimal("2")) {
            throw IllegalArgumentException("提成比例应在 0 ~ 2 之间（0.05 表示最终实付的 5%）")
        }
        store.managerName = request.managerName?.trim() ?: store.managerName
        store.commissionRate = rate.stripTrailingZeros()
        store.remark = request.remark?.trim() ?: store.remark
        store.updateTime = LocalDateTime.now()
        storeMapper.updateById(store)

        val rateSql = store.commissionRate.toPlainString()
        orderMapper.update(
            null,
            UpdateWrapper<OfflineReconOrderEntity>()
                .eq("store_name", store.storeName)
                .set("commission_rate", store.commissionRate)
                .setSql(
                    "commission_amount = CASE WHEN excluded = 1 OR refunded = 1 OR final_paid_amount <= 0 " +
                        "THEN 0 ELSE ROUND(final_paid_amount * $rateSql, 2) END"
                )
        )

        val periods = orderMapper.selectList(
            QueryWrapper<OfflineReconOrderEntity>()
                .select("DISTINCT period")
                .eq("store_name", store.storeName)
        ).mapNotNull { it.period }.distinct()
        periods.forEach { period ->
            batchMapper.selectList(QueryWrapper<OfflineReconBatchEntity>().eq("period", period))
                .forEach { batch -> refreshCommissionTotal(batch) }
        }
        return store
    }

    @Transactional
    fun deleteBatch(id: Long) {
        orderMapper.delete(QueryWrapper<OfflineReconOrderEntity>().eq("batch_id", id))
        batchMapper.deleteById(id)
    }

    private fun refreshCommissionTotal(batch: OfflineReconBatchEntity) {
        val rows = orderMapper.selectList(
            QueryWrapper<OfflineReconOrderEntity>()
                .select("commission_amount")
                .eq("batch_id", batch.id)
        )
        val total = rows.fold(BigDecimal.ZERO) { acc, row -> acc + row.commissionAmount }
        batch.commissionTotal = total.setScale(2, java.math.RoundingMode.HALF_UP)
        batch.updateTime = LocalDateTime.now()
        batchMapper.updateById(batch)
    }

    private fun resolvePeriod(period: String?): String? {
        return if (!period.isNullOrBlank()) period else latestPeriod()
    }

    private fun findBatch(period: String): OfflineReconBatchEntity? {
        return batchMapper.selectList(QueryWrapper<OfflineReconBatchEntity>().eq("period", period))
            .maxByOrNull { it.id ?: 0 }
    }

    private fun listOrders(period: String): List<OfflineReconOrderEntity> {
        return orderMapper.selectList(
            QueryWrapper<OfflineReconOrderEntity>().eq("period", period).orderByAsc("id")
        )
    }

    private fun totals(orders: List<OfflineReconOrderEntity>): ReconTotals {
        return ReconTotals(
            orderCount = orders.size,
            shopCount = orders.count { it.sourceType == "SHOP" },
            manualCount = orders.count { it.sourceType == "MANUAL" },
            matchedCount = orders.count { it.matchStatus == "MATCHED" },
            unmatchedCount = orders.count { it.matchStatus == "NOT_FOUND" },
            refundCount = orders.count { it.refundStatus == "REFUNDED" || it.refundStatus == "PARTIAL" },
            excludedCount = orders.count { it.excluded },
            payableTotal = sum(orders) { it.payableAmount },
            paidTotal = sum(orders) { it.paidAmount },
            refundTotal = sum(orders) { it.refundAmount },
            finalPaidTotal = sum(orders) { it.finalPaidAmount },
            commissionTotal = sum(orders) { it.commissionAmount }
        )
    }

    private fun platformStats(orders: List<OfflineReconOrderEntity>): List<ReconPlatformStat> {
        return orders.groupBy { it.platform }.map { (platform, rows) ->
            ReconPlatformStat(
                platform = platform,
                orderCount = rows.size,
                refundCount = rows.count { it.refundStatus == "REFUNDED" || it.refundStatus == "PARTIAL" },
                payableTotal = sum(rows) { it.payableAmount },
                paidTotal = sum(rows) { it.paidAmount },
                refundTotal = sum(rows) { it.refundAmount },
                finalPaidTotal = sum(rows) { it.finalPaidAmount },
                commissionTotal = sum(rows) { it.commissionAmount }
            )
        }.sortedByDescending { it.finalPaidTotal }
    }

    private fun statusStats(orders: List<OfflineReconOrderEntity>): List<ReconStatusStat> {
        return orders.groupBy { it.refundStatus.ifBlank { "UNKNOWN" } }.map { (status, rows) ->
            ReconStatusStat(
                status = status,
                orderCount = rows.size,
                amount = sum(rows) { it.finalPaidAmount }
            )
        }.sortedByDescending { it.orderCount }
    }

    private fun storeStats(
        orders: List<OfflineReconOrderEntity>,
        configs: Map<String, OfflineReconStoreEntity>
    ): List<ReconStoreStat> {
        return orders.groupBy { it.storeName }.map { (storeName, rows) ->
            val config = configs[storeName]
            ReconStoreStat(
                storeId = config?.id,
                storeName = storeName,
                managerName = config?.managerName ?: "",
                commissionRate = config?.commissionRate ?: OfflineReconStoreEntity.DEFAULT_COMMISSION_RATE,
                orderCount = rows.size,
                refundCount = rows.count { it.refundStatus == "REFUNDED" || it.refundStatus == "PARTIAL" },
                payableTotal = sum(rows) { it.payableAmount },
                paidTotal = sum(rows) { it.paidAmount },
                refundTotal = sum(rows) { it.refundAmount },
                finalPaidTotal = sum(rows) { it.finalPaidAmount },
                commissionTotal = sum(rows) { it.commissionAmount }
            )
        }
    }

    private fun sum(
        rows: List<OfflineReconOrderEntity>,
        selector: (OfflineReconOrderEntity) -> BigDecimal
    ): BigDecimal {
        return rows.fold(BigDecimal.ZERO) { acc, row -> acc + selector(row) }
            .setScale(2, java.math.RoundingMode.HALF_UP)
    }
}
