package com.soofashion.mpts.module.compass.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.compass.dao.CompassSkuSalesMapper
import com.soofashion.mpts.module.compass.entity.CompassSkuSalesEntity
import org.springframework.stereotype.Service
import java.time.LocalDate

/**
 * 罗盘货号粒度销售明细 分页查询
 *
 * 排序：stat_date desc, sales_amount desc, id desc。
 * 过滤：stat_date 区间（含端点）、msn / osn 模糊匹配。
 * 首次上架时间取罗盘导出的「首次上架时间」，不随查询区间变化；老数据缺失时回退最早统计日期。
 */
@Service
class CompassSalesQueryService(
    private val compassMapper: CompassSkuSalesMapper
) {

    fun page(
        pageNum: Long,
        pageSize: Long,
        startDate: LocalDate?,
        endDate: LocalDate?,
        msn: String?,
        osn: String?
    ): Page<CompassSkuSalesEntity> {
        val wrapper = QueryWrapper<CompassSkuSalesEntity>()
            .ge(startDate != null, "stat_date", startDate)
            .le(endDate != null, "stat_date", endDate)
            .like(!msn.isNullOrBlank(), "msn", msn?.trim())
            .like(!osn.isNullOrBlank(), "osn", osn?.trim())
            .orderByDesc("stat_date", "sales_amount", "id")
        val page = compassMapper.selectPage(Page(pageNum, pageSize), wrapper)
        val msns = page.records.map { it.msn }.filter { it.isNotBlank() }.distinct()
        if (msns.isNotEmpty()) {
            val firstDates = compassMapper.selectFirstDatesByMsns(msns)
                .associate { it.code to it.firstDate }
            page.records.forEach { it.firstListedDate = firstDates[it.msn] }
        }
        return page
    }
}
