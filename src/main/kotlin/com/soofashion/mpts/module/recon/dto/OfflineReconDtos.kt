package com.soofashion.mpts.module.recon.dto

import com.soofashion.mpts.module.recon.entity.OfflineReconBatchEntity
import com.soofashion.mpts.module.recon.entity.OfflineReconOrderEntity
import com.soofashion.mpts.module.recon.entity.OfflineReconStoreEntity
import java.math.BigDecimal

data class ReconTotals(
    var orderCount: Int = 0,
    var shopCount: Int = 0,
    var manualCount: Int = 0,
    var matchedCount: Int = 0,
    var unmatchedCount: Int = 0,
    var refundCount: Int = 0,
    var excludedCount: Int = 0,
    var payableTotal: BigDecimal = BigDecimal.ZERO,
    var paidTotal: BigDecimal = BigDecimal.ZERO,
    var refundTotal: BigDecimal = BigDecimal.ZERO,
    var finalPaidTotal: BigDecimal = BigDecimal.ZERO,
    var commissionTotal: BigDecimal = BigDecimal.ZERO
)

data class ReconPlatformStat(
    var platform: String = "",
    var orderCount: Int = 0,
    var refundCount: Int = 0,
    var payableTotal: BigDecimal = BigDecimal.ZERO,
    var paidTotal: BigDecimal = BigDecimal.ZERO,
    var refundTotal: BigDecimal = BigDecimal.ZERO,
    var finalPaidTotal: BigDecimal = BigDecimal.ZERO,
    var commissionTotal: BigDecimal = BigDecimal.ZERO
)

data class ReconStatusStat(
    var status: String = "",
    var orderCount: Int = 0,
    var amount: BigDecimal = BigDecimal.ZERO
)

data class ReconStoreStat(
    var storeId: Long? = null,
    var storeName: String = "",
    var managerName: String = "",
    var commissionRate: BigDecimal = OfflineReconStoreEntity.DEFAULT_COMMISSION_RATE,
    var orderCount: Int = 0,
    var refundCount: Int = 0,
    var payableTotal: BigDecimal = BigDecimal.ZERO,
    var paidTotal: BigDecimal = BigDecimal.ZERO,
    var refundTotal: BigDecimal = BigDecimal.ZERO,
    var finalPaidTotal: BigDecimal = BigDecimal.ZERO,
    var commissionTotal: BigDecimal = BigDecimal.ZERO
)

data class ReconSummaryResponse(
    var period: String = "",
    var batch: OfflineReconBatchEntity? = null,
    var totals: ReconTotals = ReconTotals(),
    var platforms: List<ReconPlatformStat> = emptyList(),
    var statuses: List<ReconStatusStat> = emptyList(),
    var stores: List<ReconStoreStat> = emptyList()
)

data class ReconDetailPage(
    var records: List<OfflineReconOrderEntity> = emptyList(),
    var total: Long = 0,
    var current: Long = 1,
    var size: Long = 20,
    var pages: Long = 0,
    var totals: ReconTotals = ReconTotals()
)

data class ReconStoreUpdateRequest(
    var id: Long? = null,
    var managerName: String? = null,
    var commissionRate: BigDecimal? = null,
    var remark: String? = null
)

data class ReconStoreConfigResponse(
    var stores: List<OfflineReconStoreEntity> = emptyList(),
    var stats: List<ReconStoreStat> = emptyList()
)
