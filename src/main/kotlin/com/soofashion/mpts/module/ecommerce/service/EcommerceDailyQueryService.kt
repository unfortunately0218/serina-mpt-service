package com.soofashion.mpts.module.ecommerce.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.ecommerce.dao.PddDailySalesMapper
import com.soofashion.mpts.module.ecommerce.dao.TmallDailySalesMapper
import com.soofashion.mpts.module.ecommerce.entity.PddDailySalesEntity
import com.soofashion.mpts.module.ecommerce.entity.TmallDailySalesEntity
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate

/**
 * 天猫/拼多多日销数据查询与在线修改。
 */
@Service
class EcommerceDailyQueryService(
    private val tmallMapper: TmallDailySalesMapper,
    private val pddMapper: PddDailySalesMapper
) {

    fun tmallPage(
        pageNum: Long,
        pageSize: Long,
        startDate: LocalDate?,
        endDate: LocalDate?,
        storeName: String?
    ): Page<TmallDailySalesEntity> {
        val wrapper = QueryWrapper<TmallDailySalesEntity>()
            .ge(startDate != null, "stat_date", startDate)
            .le(endDate != null, "stat_date", endDate)
            .like(!storeName.isNullOrBlank(), "store_name", storeName?.trim())
            .orderByDesc("stat_date")
            .orderByAsc("store_name")
        return tmallMapper.selectPage(Page(pageNum, pageSize), wrapper)
    }

    fun pddPage(
        pageNum: Long,
        pageSize: Long,
        startDate: LocalDate?,
        endDate: LocalDate?
    ): Page<PddDailySalesEntity> {
        val wrapper = QueryWrapper<PddDailySalesEntity>()
            .ge(startDate != null, "stat_date", startDate)
            .le(endDate != null, "stat_date", endDate)
            .orderByDesc("stat_date")
        return pddMapper.selectPage(Page(pageNum, pageSize), wrapper)
    }

    @Transactional
    fun tmallCreate(entity: TmallDailySalesEntity): TmallDailySalesEntity {
        requireNotNull(entity.statDate) { "统计日期不能为空" }
        require(entity.storeName.isNotBlank()) { "店铺名称不能为空" }
        entity.id = null
        val exists = tmallMapper.selectCount(
            QueryWrapper<TmallDailySalesEntity>()
                .eq("stat_date", entity.statDate)
                .eq("store_name", entity.storeName)
        ) > 0
        require(!exists) { "该统计日期与店铺名称已存在，请直接编辑" }
        tmallMapper.insert(entity)
        return tmallMapper.selectById(entity.id) ?: throw IllegalStateException("新建失败")
    }

    @Transactional
    fun pddCreate(entity: PddDailySalesEntity): PddDailySalesEntity {
        requireNotNull(entity.statDate) { "数据日期不能为空" }
        entity.id = null
        val exists = pddMapper.selectCount(
            QueryWrapper<PddDailySalesEntity>().eq("stat_date", entity.statDate)
        ) > 0
        require(!exists) { "该数据日期已存在，请直接编辑" }
        pddMapper.insert(entity)
        return pddMapper.selectById(entity.id) ?: throw IllegalStateException("新建失败")
    }

    @Transactional
    fun tmallUpdate(id: Long, entity: TmallDailySalesEntity): TmallDailySalesEntity {
        require(id > 0) { "ID 不合法" }
        requireNotNull(entity.statDate) { "统计日期不能为空" }
        require(entity.storeName.isNotBlank()) { "店铺名称不能为空" }
        entity.id = id
        tmallMapper.updateAll(entity)
        return tmallMapper.selectById(id) ?: throw IllegalArgumentException("记录不存在：$id")
    }

    @Transactional
    fun pddUpdate(id: Long, entity: PddDailySalesEntity): PddDailySalesEntity {
        require(id > 0) { "ID 不合法" }
        requireNotNull(entity.statDate) { "数据日期不能为空" }
        entity.id = id
        pddMapper.updateAll(entity)
        return pddMapper.selectById(id) ?: throw IllegalArgumentException("记录不存在：$id")
    }
}
