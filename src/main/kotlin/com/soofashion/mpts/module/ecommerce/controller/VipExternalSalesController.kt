package com.soofashion.mpts.module.ecommerce.controller

import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.mq.AsyncImportSubmitService
import com.soofashion.mpts.common.mq.AsyncImportTypes
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.ecommerce.dto.VipExternalOverview
import com.soofashion.mpts.module.ecommerce.dto.VipExternalChannelDailyRow
import com.soofashion.mpts.module.ecommerce.dto.VipExternalSalesDetailRow
import com.soofashion.mpts.module.ecommerce.service.VipExternalSalesService
import com.soofashion.mpts.module.user.security.CustomUserDetails
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import java.time.LocalDate

/**
 * 唯品会站外销售：Excel 明细导入 + 区间汇总（供日报表 / 首页看板 / 平台时间轴引用）。
 */
@RestController
@RequestMapping("/api/ecommerce/vip-external-sales")
class VipExternalSalesController(
    private val service: VipExternalSalesService,
    private val asyncImportSubmitService: AsyncImportSubmitService
) {

    @RequiresPermission(
        "compass:sales:external:view",
        "ecommerce:daily-report:view",
        "ecommerce:shop-daily:view"
    )
    @GetMapping("/page")
    fun page(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) startDate: LocalDate?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) endDate: LocalDate?,
        @RequestParam(required = false) channelName: String?,
        @RequestParam(required = false) keyword: String?
    ): ResponseResult<Page<VipExternalSalesDetailRow>> {
        return try {
            if (startDate != null && endDate != null && startDate.isAfter(endDate)) {
                return ResponseResult.error("开始日期不能晚于结束日期")
            }
            ResponseResult.success(service.page(pageNum, pageSize, startDate, endDate, channelName, keyword))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询站外销售明细失败")
        }
    }

    @RequiresPermission(
        "compass:sales:external:view",
        "ecommerce:daily-report:view",
        "ecommerce:shop-daily:view"
    )
    @GetMapping("/channels")
    fun channels(): ResponseResult<List<String>> =
        ResponseResult.success(service.channels())

    @RequiresPermission(
        "compass:analysis:channel:view",
        "compass:sales:external:view",
        "ecommerce:daily-report:view",
        "ecommerce:shop-daily:view"
    )
    @GetMapping("/channel-daily")
    fun channelDaily(
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) startDate: LocalDate,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) endDate: LocalDate
    ): ResponseResult<List<VipExternalChannelDailyRow>> {
        return try {
            if (startDate.isAfter(endDate)) return ResponseResult.error("开始日期不能晚于结束日期")
            ResponseResult.success(service.channelDaily(startDate, endDate))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询站外渠道趋势失败")
        }
    }

    @RequiresPermission(
        "compass:analysis:channel:view",
        "compass:sales:external:view",
        "ecommerce:daily-report:view",
        "ecommerce:shop-daily:view"
    )
    @GetMapping("/overview")
    fun overview(
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) startDate: LocalDate,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) endDate: LocalDate,
        @RequestParam(defaultValue = "20") topLimit: Int
    ): ResponseResult<VipExternalOverview> {
        return try {
            if (startDate.isAfter(endDate)) return ResponseResult.error("开始日期不能晚于结束日期")
            ResponseResult.success(service.overview(startDate, endDate, topLimit))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询站外销售数据失败")
        }
    }

    @OperationLog(module = "电商数据", action = "导入唯品会站外销售明细")
    @RequiresPermission(
        "compass:sales:external:import",
        "ecommerce:daily-report:edit",
        "ecommerce:shop-daily:import"
    )
    @PostMapping("/import")
    fun import(@RequestParam("file") file: MultipartFile): ResponseResult<Long> {
        return try {
            if (file.isEmpty) return ResponseResult.error("请选择要导入的 Excel 文件")
            val name = file.originalFilename.orEmpty().lowercase()
            if (!name.endsWith(".xlsx") && !name.endsWith(".xls")) {
                return ResponseResult.error("仅支持 .xlsx / .xls 文件")
            }
            val user = SecurityContextHolder.getContext().authentication?.principal as? CustomUserDetails
            val operator = user?.username ?: "system"
            // 导入人与提交人一起落进 payload，worker 线程里写 create_by 用
            val extra = mapOf("userId" to user?.getUserId())
            val taskId = asyncImportSubmitService.submit(
                AsyncImportTypes.VIP_EXTERNAL_SALES,
                mapOf("file" to file),
                operator,
                extra
            )
            ResponseResult.success(taskId)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "导入站外销售明细失败")
        }
    }
}
