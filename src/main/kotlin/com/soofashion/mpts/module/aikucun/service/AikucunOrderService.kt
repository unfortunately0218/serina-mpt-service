package com.soofashion.mpts.module.aikucun.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.aikucun.dao.AikucunOrderItemMapper
import com.soofashion.mpts.module.aikucun.dao.AikucunOrderMapper
import com.soofashion.mpts.module.aikucun.dto.AikucunOrderDetailVO
import com.soofashion.mpts.module.aikucun.entity.AikucunOrderEntity
import com.soofashion.mpts.module.aikucun.entity.AikucunOrderItemEntity
import org.springframework.stereotype.Service
import java.time.LocalDateTime

/**
 * 爱库存订单查询（只读）。数据由 [AikucunOrderSyncService] 写入。
 */
@Service
class AikucunOrderService(
    private val orderMapper: AikucunOrderMapper,
    private val itemMapper: AikucunOrderItemMapper
) {

    fun page(
        pageNum: Long,
        pageSize: Long,
        orderNo: String?,
        status: Int?,
        keyword: String?,
        startTime: LocalDateTime?,
        endTime: LocalDateTime?
    ): Page<AikucunOrderEntity> {
        val page = Page<AikucunOrderEntity>(pageNum.coerceAtLeast(1), pageSize.coerceIn(1, 200))
        val wrapper = QueryWrapper<AikucunOrderEntity>()
        if (!orderNo.isNullOrBlank()) {
            wrapper.and {
                it.like("order_no", orderNo.trim()).or().like("out_order_no", orderNo.trim())
            }
        }
        if (status != null && status > 0) {
            wrapper.eq("status", status)
        }
        if (!keyword.isNullOrBlank()) {
            val kw = keyword.trim()
            wrapper.and {
                it.like("receiver_name_mask", kw)
                    .or().like("receiver_mobile_mask", kw)
                    .or().like("receiver_detail_address_mask", kw)
                    .or().like("activity_name", kw)
            }
        }
        if (startTime != null) wrapper.ge("order_create_time", startTime)
        if (endTime != null) wrapper.le("order_create_time", endTime)
        wrapper.orderByDesc("order_create_time").orderByDesc("id")

        val result = orderMapper.selectPage(page, wrapper)
        fillGoodsSummary(result.records)
        return result
    }

    fun detail(orderNo: String): AikucunOrderDetailVO? {
        val order = orderMapper.selectOne(
            QueryWrapper<AikucunOrderEntity>().eq("order_no", orderNo)
        ) ?: return null
        val items = itemMapper.selectList(
            QueryWrapper<AikucunOrderItemEntity>()
                .eq("order_no", orderNo)
                .orderByAsc("id")
        )
        return AikucunOrderDetailVO(order, items)
    }

    private fun fillGoodsSummary(records: List<AikucunOrderEntity>) {
        if (records.isEmpty()) return
        val orderNos = records.map { it.orderNo }
        val items = itemMapper.selectList(
            QueryWrapper<AikucunOrderItemEntity>()
                .`in`("order_no", orderNos)
                .orderByAsc("id")
        )
        val grouped = items.groupBy { it.orderNo }
        records.forEach { order ->
            val list = grouped[order.orderNo].orEmpty()
            order.itemCount = list.size
            order.goodsSummary = list.firstOrNull()?.goodsName
        }
    }
}
