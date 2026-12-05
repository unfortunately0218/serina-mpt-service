package com.soofashion.mpts.module.recon.controller

import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.mq.AsyncImportSubmitService
import com.soofashion.mpts.common.mq.AsyncImportTypes
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.recon.dto.ReconDetailPage
import com.soofashion.mpts.module.recon.dto.ReconStoreConfigResponse
import com.soofashion.mpts.module.recon.dto.ReconStoreUpdateRequest
import com.soofashion.mpts.module.recon.dto.ReconSummaryResponse
import com.soofashion.mpts.module.recon.entity.OfflineReconBatchEntity
import com.soofashion.mpts.module.recon.entity.OfflineReconStoreEntity
import com.soofashion.mpts.module.recon.service.OfflineReconQueryService
import org.slf4j.LoggerFactory
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

/**
 * 线下业务对账：衣销易线下店电商发货按月结算。
 * 发货未退款才计提成，退款订单保留买家应付/实付金额，不产生提成。
 */
@RestController
@RequestMapping("/api/offline-recon")
class OfflineReconController(
    private val queryService: OfflineReconQueryService,
    private val asyncImportSubmitService: AsyncImportSubmitService
) {

    private val log = LoggerFactory.getLogger(OfflineReconController::class.java)

    @RequiresPermission("offline-recon:overview:view")
    @GetMapping("/batches")
    fun batches(): ResponseResult<List<OfflineReconBatchEntity>> {
        return try {
            ResponseResult.success(queryService.batches())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载对账批次失败")
        }
    }

    @RequiresPermission("offline-recon:overview:view")
    @GetMapping("/summary")
    fun summary(@RequestParam(required = false) period: String?): ResponseResult<ReconSummaryResponse> {
        return try {
            ResponseResult.success(queryService.summary(period))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载对账汇总失败")
        }
    }

    @RequiresPermission("offline-recon:detail:view")
    @GetMapping("/orders")
    fun orders(
        @RequestParam(required = false) period: String?,
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) platform: String?,
        @RequestParam(required = false) storeName: String?,
        @RequestParam(required = false) sourceType: String?,
        @RequestParam(required = false) refundStatus: String?,
        @RequestParam(required = false) matchStatus: String?,
        @RequestParam(required = false) keyword: String?
    ): ResponseResult<ReconDetailPage> {
        return try {
            ResponseResult.success(
                queryService.detail(
                    period, pageNum, pageSize, platform, storeName, sourceType,
                    refundStatus, matchStatus, keyword
                )
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载对账明细失败")
        }
    }

    @RequiresPermission("offline-recon:commission:view")
    @GetMapping("/stores")
    fun stores(@RequestParam(required = false) period: String?): ResponseResult<ReconStoreConfigResponse> {
        return try {
            ResponseResult.success(queryService.storeConfig(period))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "加载门店提成失败")
        }
    }

    @OperationLog(module = "线下业务对账", action = "更新门店提成配置")
    @RequiresPermission("offline-recon:commission:edit")
    @PutMapping("/stores/{id}")
    fun updateStore(
        @PathVariable id: Long,
        @RequestBody request: ReconStoreUpdateRequest
    ): ResponseResult<OfflineReconStoreEntity> {
        return try {
            request.id = id
            ResponseResult.success(queryService.updateStore(request))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "更新门店提成失败")
        }
    }

    @OperationLog(module = "线下业务对账", action = "导入月度对账")
    @RequiresPermission("offline-recon:overview:import")
    @PostMapping("/import")
    fun import(
        @RequestParam("period") period: String,
        @RequestParam("rawFile") rawFile: MultipartFile,
        @RequestParam("tmallFile") tmallFile: MultipartFile,
        @RequestParam(value = "vipFile", required = false) vipFile: MultipartFile?,
        @RequestParam(value = "manualFile", required = false) manualFile: MultipartFile?
    ): ResponseResult<Long> {
        return try {
            val files = linkedMapOf("rawFile" to rawFile, "tmallFile" to tmallFile)
            if (vipFile != null && !vipFile.isEmpty) files["vipFile"] = vipFile
            if (manualFile != null && !manualFile.isEmpty) files["manualFile"] = manualFile
            val taskId = asyncImportSubmitService.submit(
                AsyncImportTypes.OFFLINE_RECON,
                files,
                currentUsername(),
                mapOf("period" to period.trim())
            )
            ResponseResult.success(taskId)
        } catch (e: Exception) {
            log.error("线下业务对账导入提交失败 period=$period", e)
            ResponseResult.error(e.message ?: "线下业务对账导入失败")
        }
    }

    @OperationLog(module = "线下业务对账", action = "删除对账批次")
    @RequiresPermission("offline-recon:overview:delete")
    @DeleteMapping("/batches/{id}")
    fun deleteBatch(@PathVariable id: Long): ResponseResult<Unit?> {
        return try {
            queryService.deleteBatch(id)
            ResponseResult.success(null)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "删除对账批次失败")
        }
    }

    private fun currentUsername(): String {
        return SecurityContextHolder.getContext().authentication?.name ?: ""
    }
}
