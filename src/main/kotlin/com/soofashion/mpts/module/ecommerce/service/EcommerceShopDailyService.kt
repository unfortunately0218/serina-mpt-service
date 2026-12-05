package com.soofashion.mpts.module.ecommerce.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.ecommerce.dao.EcommerceShopDailyMapper
import com.soofashion.mpts.module.ecommerce.dao.PddDailySalesMapper
import com.soofashion.mpts.module.ecommerce.dao.TmallDailySalesMapper
import com.soofashion.mpts.module.ecommerce.dto.EcommerceShopDailyQuickSaveRequest
import com.soofashion.mpts.module.ecommerce.entity.EcommerceShopDailyEntity
import com.soofashion.mpts.module.ecommerce.entity.PddDailySalesEntity
import com.soofashion.mpts.module.ecommerce.entity.TmallDailySalesEntity
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.LocalDate

/**
 * 店铺日销：店铺 + 日期唯一，可编辑店铺/日期/销售量/销售额/客户数；
 * 仅保存店铺编辑中创建的自定义店铺，内置店铺由平台数据管理。
 */
@Service
class EcommerceShopDailyService(
    private val dailyMapper: EcommerceShopDailyMapper,
    private val tmallMapper: TmallDailySalesMapper,
    private val pddMapper: PddDailySalesMapper,
    private val shopService: EcommerceShopService
) {

    fun page(
        pageNum: Long,
        pageSize: Long,
        startDate: LocalDate?,
        endDate: LocalDate?,
        shopKey: String?
    ): Page<EcommerceShopDailyEntity> {
        val wrapper = QueryWrapper<EcommerceShopDailyEntity>()
            .ge(startDate != null, "stat_date", startDate)
            .le(endDate != null, "stat_date", endDate)
            .eq(!shopKey.isNullOrBlank(), "shop_key", shopKey?.trim())
            .orderByDesc("stat_date")
            .orderByAsc("shop_key")
        return dailyMapper.selectPage(Page(pageNum, pageSize), wrapper)
    }

    @Transactional
    fun create(entity: EcommerceShopDailyEntity): EcommerceShopDailyEntity {
        val shopKey = requireCustomShop(entity.shopKey)
        val statDate = requireNotNull(entity.statDate) { "统计日期不能为空" }
        validateMetrics(entity)
        val exists = dailyMapper.selectCount(
            QueryWrapper<EcommerceShopDailyEntity>()
                .eq("shop_key", shopKey)
                .eq("stat_date", statDate)
        ) > 0
        require(!exists) { "该店铺当天已有数据，请直接编辑" }
        entity.id = null
        entity.shopKey = shopKey
        dailyMapper.insert(entity)
        return dailyMapper.selectById(entity.id) ?: throw IllegalStateException("新建失败")
    }

    @Transactional
    fun update(id: Long, entity: EcommerceShopDailyEntity): EcommerceShopDailyEntity {
        require(id > 0) { "ID 不合法" }
        requireNotNull(dailyMapper.selectById(id)) { "记录不存在：$id" }
        val shopKey = requireCustomShop(entity.shopKey)
        val statDate = requireNotNull(entity.statDate) { "统计日期不能为空" }
        validateMetrics(entity)
        val exists = dailyMapper.selectCount(
            QueryWrapper<EcommerceShopDailyEntity>()
                .eq("shop_key", shopKey)
                .eq("stat_date", statDate)
                .ne("id", id)
        ) > 0
        require(!exists) { "该店铺当天已有数据，请直接编辑" }
        entity.id = id
        entity.shopKey = shopKey
        dailyMapper.updateById(entity)
        return dailyMapper.selectById(id) ?: throw IllegalArgumentException("记录不存在：$id")
    }

    @Transactional
    fun delete(id: Long) {
        require(id > 0) { "ID 不合法" }
        dailyMapper.deleteById(id)
    }

    /** 日报表快捷编辑：按店铺 + 日期 upsert 销售额，保留已有销售量与客户数 */
    @Transactional
    fun quickSave(request: EcommerceShopDailyQuickSaveRequest): EcommerceShopDailyEntity {
        val shopKey = requireCustomShop(request.shopKey)
        val statDate = requireNotNull(request.statDate) { "统计日期不能为空" }
        val amount = requireNotNull(request.salesAmount) { "销售额不能为空" }
        require(amount.signum() >= 0) { "销售额不能为负数" }
        return saveCustom(shopKey, statDate, amount)
    }

    /**
     * 日报表快捷编辑（按平台路由）：天猫写 tmall_daily_sales.pay_amount，
     * 拼多多写 pdd_daily_sales.sales_amount，自定义店铺写 ecommerce_shop_daily。
     * 不存在对应记录时创建，存在时只更新销售额字段。
     */
    @Transactional
    fun quickSaveRouted(request: EcommerceShopDailyQuickSaveRequest) {
        val shop = shopService.requireShop(request.shopKey)
        val statDate = requireNotNull(request.statDate) { "统计日期不能为空" }
        val amount = requireNotNull(request.salesAmount) { "销售额不能为空" }
        require(amount.signum() >= 0) { "销售额不能为负数" }
        when {
            shop.platform == EcommerceShopService.PLATFORM_VIP ||
                shop.platform == EcommerceShopService.PLATFORM_AIKUCUN ->
                throw IllegalArgumentException("该店铺日销由平台数据管理，不支持手工编辑")
            !shop.builtin -> saveCustom(shop.shopKey, statDate, amount)
            shop.platform == EcommerceShopService.PLATFORM_TMALL -> saveTmall(shop.shopName, statDate, amount)
            shop.platform == EcommerceShopService.PLATFORM_PDD -> savePdd(statDate, amount)
            else -> throw IllegalArgumentException("该店铺没有可写入的日销数据源")
        }
    }

    private fun saveCustom(
        shopKey: String,
        statDate: LocalDate,
        amount: BigDecimal
    ): EcommerceShopDailyEntity {
        val existing = dailyMapper.selectOne(
            QueryWrapper<EcommerceShopDailyEntity>()
                .eq("shop_key", shopKey)
                .eq("stat_date", statDate)
        )
        if (existing == null) {
            val entity = EcommerceShopDailyEntity(
                shopKey = shopKey,
                statDate = statDate,
                salesAmount = amount
            )
            dailyMapper.insert(entity)
            return dailyMapper.selectById(entity.id) ?: entity
        }
        existing.salesAmount = amount
        dailyMapper.updateById(existing)
        return existing
    }

    private fun saveTmall(storeName: String, statDate: LocalDate, amount: BigDecimal) {
        val existing = tmallMapper.selectOne(
            QueryWrapper<TmallDailySalesEntity>()
                .eq("stat_date", statDate)
                .eq("store_name", storeName)
        )
        if (existing == null) {
            tmallMapper.insert(
                TmallDailySalesEntity(
                    statDate = statDate,
                    storeName = storeName,
                    payAmount = amount
                )
            )
        } else {
            tmallMapper.updatePayAmount(requireNotNull(existing.id), amount)
        }
    }

    private fun savePdd(statDate: LocalDate, amount: BigDecimal) {
        val existing = pddMapper.selectOne(
            QueryWrapper<PddDailySalesEntity>().eq("stat_date", statDate)
        )
        if (existing == null) {
            pddMapper.insert(PddDailySalesEntity(statDate = statDate, salesAmount = amount))
        } else {
            pddMapper.updateSalesAmount(requireNotNull(existing.id), amount)
        }
    }

    /** 其他店铺日销只允许自定义店铺（店铺编辑中创建） */
    private fun requireCustomShop(shopKey: String): String {
        val shop = shopService.requireShop(shopKey)
        require(!shop.builtin) {
            "内置店铺日销由平台数据管理，请在天猫/拼多多日销页或日报表中维护"
        }
        return shop.shopKey
    }

    private fun validateMetrics(entity: EcommerceShopDailyEntity) {
        require(entity.salesQty == null || entity.salesQty!! >= 0) { "销售量不能为负数" }
        require(entity.customerCount == null || entity.customerCount!! >= 0) { "客户数不能为负数" }
        require(entity.salesAmount == null || entity.salesAmount!!.signum() >= 0) { "销售额不能为负数" }
    }
}
