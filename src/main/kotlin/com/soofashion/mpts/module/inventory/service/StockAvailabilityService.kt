package com.soofashion.mpts.module.inventory.service

import com.soofashion.mpts.module.inventory.dao.StockoutForecastMapper
import org.springframework.stereotype.Service

/**
 * 可售库存快照：箱及仓位净库存 + 云仓可售库存。
 *
 * 条码以「最长货号前缀」归属到货号，再按款号汇总，供各业务页面复用。
 * 货号目录与条码归属仅在导入批次后变化，因此快照带 TTL 缓存、导入完成后主动失效，
 * 避免每次列表请求都重复做全量目录查询和条码归属计算。
 */
@Service
class StockAvailabilityService(
    private val mapper: StockoutForecastMapper
) {

    companion object {
        /** 导入完成后会主动失效，TTL 仅作为外部改库时的兜底 */
        private const val CACHE_TTL_MS = 5 * 60 * 1000L
        private const val QUERY_CHUNK_SIZE = 500
    }

    data class StockCell(var boxStock: Int = 0, var cloudStock: Int = 0) {
        val total: Int get() = boxStock + cloudStock
    }

    private data class Snapshot(
        val msnSet: Set<String>,
        val msnLengths: List<Int>,
        val cellsByMsn: Map<String, StockCell>
    )

    private data class CachedSnapshot(val snapshot: Snapshot, val expiresAt: Long)

    @Volatile
    private var cached: CachedSnapshot? = null

    fun invalidate() {
        cached = null
    }

    private fun snapshot(): Snapshot {
        cached?.takeIf { it.expiresAt > System.currentTimeMillis() }?.let { return it.snapshot }
        synchronized(this) {
            cached?.takeIf { it.expiresAt > System.currentTimeMillis() }?.let { return it.snapshot }
            return buildSnapshot().also {
                cached = CachedSnapshot(it, System.currentTimeMillis() + CACHE_TTL_MS)
            }
        }
    }

    private fun buildSnapshot(): Snapshot {
        val msns = mapper.selectDistinctMsns()
        val msnSet = msns.toHashSet()
        val msnLengths = msns.asSequence().map { it.length }.distinct().sortedDescending().toList()
        val cells = HashMap<String, StockCell>()
        mapper.selectBoxStockByBarcode("ALL").forEach { row ->
            resolveMsn(row.barcode, msnSet, msnLengths)?.let { msn ->
                cells.getOrPut(msn) { StockCell() }.boxStock += row.stock
            }
        }
        mapper.selectCloudStockByBarcode().forEach { row ->
            resolveMsn(row.barcode, msnSet, msnLengths)?.let { msn ->
                cells.getOrPut(msn) { StockCell() }.cloudStock += row.stock
            }
        }
        return Snapshot(msnSet, msnLengths, cells)
    }

    private fun resolveMsn(barcode: String, msnSet: Set<String>, msnLengths: List<Int>): String? {
        for (len in msnLengths) {
            if (len > barcode.length) continue
            val candidate = barcode.substring(0, len)
            if (candidate in msnSet) return candidate
        }
        return null
    }

    /** 按款号汇总库存，仅统计传入的款号 */
    fun stockByOsn(osns: Set<String>): Map<String, StockCell> {
        if (osns.isEmpty()) return emptyMap()
        val snapshot = snapshot()
        val msnToOsn = osns.toList().chunked(QUERY_CHUNK_SIZE)
            .flatMap { mapper.selectMsnOsnByOsns(it) }
            .associate { it.msn to it.osn }
        if (msnToOsn.isEmpty()) return emptyMap()
        val result = HashMap<String, StockCell>()
        msnToOsn.forEach { (msn, osn) ->
            val cell = snapshot.cellsByMsn[msn] ?: return@forEach
            val target = result.getOrPut(osn) { StockCell() }
            target.boxStock += cell.boxStock
            target.cloudStock += cell.cloudStock
        }
        return result
    }

    /** 按货号汇总库存，仅统计传入的货号 */
    fun stockByMsn(msns: Set<String>): Map<String, StockCell> {
        if (msns.isEmpty()) return emptyMap()
        val snapshot = snapshot()
        val result = HashMap<String, StockCell>()
        msns.forEach { msn ->
            val cell = snapshot.cellsByMsn[msn] ?: return@forEach
            result[msn] = cell.copy()
        }
        return result
    }
}
