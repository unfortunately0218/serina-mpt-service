package com.soofashion.mpts.module.ecommerce.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.soofashion.mpts.module.ecommerce.dao.EcommerceBuiltinShopCodeMapper
import com.soofashion.mpts.module.ecommerce.dao.EcommerceCustomShopMapper
import com.soofashion.mpts.module.ecommerce.dao.EcommerceShopDailyMapper
import com.soofashion.mpts.module.ecommerce.dao.EcommerceShopSortMapper
import com.soofashion.mpts.module.ecommerce.dao.EcommerceShopTargetMapper
import com.soofashion.mpts.module.ecommerce.dao.PlatformTimelineMapper
import com.soofashion.mpts.module.ecommerce.dto.EcommerceBuiltinShopCodeRequest
import com.soofashion.mpts.module.ecommerce.dto.EcommerceShopOption
import com.soofashion.mpts.module.ecommerce.dto.EcommerceShopSaveRequest
import com.soofashion.mpts.module.ecommerce.entity.EcommerceBuiltinShopCodeEntity
import com.soofashion.mpts.module.ecommerce.entity.EcommerceCustomShopEntity
import com.soofashion.mpts.module.ecommerce.entity.EcommerceShopDailyEntity
import com.soofashion.mpts.module.ecommerce.entity.EcommerceShopSortEntity
import com.soofashion.mpts.module.ecommerce.entity.EcommerceShopTargetEntity
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 电商店铺注册：内置店铺（唯品会主仓/分仓、天猫各店、拼多多、爱库存）由平台数据实时派生，
 * 不可新增或删除，代号可通过 ecommerce_builtin_shop_code 覆盖；
 * 自定义店铺落 ecommerce_custom_shop，支持增删改。
 */
@Service
class EcommerceShopService(
    private val customMapper: EcommerceCustomShopMapper,
    private val builtinCodeMapper: EcommerceBuiltinShopCodeMapper,
    private val dailyMapper: EcommerceShopDailyMapper,
    private val targetMapper: EcommerceShopTargetMapper,
    private val sortMapper: EcommerceShopSortMapper,
    private val timelineMapper: PlatformTimelineMapper
) {

    companion object {
        const val PLATFORM_VIP = "vip"
        const val PLATFORM_TMALL = "tmall"
        const val PLATFORM_PDD = "pdd"
        const val PLATFORM_AIKUCUN = "aikucun"
        /** 内置身份段，不随代号变化 */
        const val VIP_MAIN = "main"
        const val KEY_SEPARATOR = "|"
        const val MAIN_WAREHOUSE = "主仓"
        const val VIP_MAIN_NAME = "主仓（含线下款）"
        const val MAIN_CODE = "主仓"
        const val PDD_CODE = "拼多多"
        const val AIKUCUN_CODE = "爱库存"
        const val MAX_CODE_LENGTH = 128
    }

    /** 内置店铺原始定义。baseKey 是派生出的稳定身份，代号被覆盖后仍用它找回覆盖记录。 */
    private data class BuiltinSeed(
        val baseKey: String,
        val platform: String,
        val shopName: String,
        val defaultCode: String
    )

    private fun builtinSeeds(): List<BuiltinSeed> {
        val vip = listOf(
            BuiltinSeed(keyOf(PLATFORM_VIP, VIP_MAIN), PLATFORM_VIP, VIP_MAIN_NAME, MAIN_CODE)
        ) + warehouseSeeds()
        val tmall = timelineMapper.selectTmallStores().map { store ->
            BuiltinSeed(keyOf(PLATFORM_TMALL, store), PLATFORM_TMALL, store, store)
        }
        val pdd = listOf(
            BuiltinSeed(PLATFORM_PDD, PLATFORM_PDD, PDD_CODE, PDD_CODE)
        )
        val aikucun = listOf(
            BuiltinSeed(
                keyOf(PLATFORM_AIKUCUN, AIKUCUN_CODE),
                PLATFORM_AIKUCUN,
                AIKUCUN_CODE,
                AIKUCUN_CODE
            )
        )
        return vip + tmall + pdd + aikucun
    }

    /** 唯品会分仓：取款号前缀配置中的仓库组，主仓系（含线下款）已并入主仓店铺 */
    private fun warehouseSeeds(): List<BuiltinSeed> =
        timelineMapper.selectWarehouseGroups()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith(MAIN_WAREHOUSE) }
            .distinct()
            .map { group ->
                BuiltinSeed(
                    baseKey = keyOf(PLATFORM_VIP, "wh:$group"),
                    platform = PLATFORM_VIP,
                    shopName = group,
                    defaultCode = group
                )
            }

    private fun codeOverrides(): Map<String, String> =
        builtinCodeMapper.selectList(null).associate { it.baseKey to it.shopCode }

    private fun currentKey(seed: BuiltinSeed, overrides: Map<String, String>): String =
        keyOf(seed.platform, overrides[seed.baseKey] ?: seed.defaultCode)

    /** 全部店铺：按排序值升序，未设置排序的店铺排在最后；同值时保持内置在前、自定义在后 */
    fun list(): List<EcommerceShopOption> =
        (builtinShops() + customShops()).sortedBy { it.sortOrder ?: Int.MAX_VALUE }

    fun builtinShops(): List<EcommerceShopOption> {
        val overrides = codeOverrides()
        val sorts = sortOrderMap()
        return builtinSeeds().map { seed ->
            val code = overrides[seed.baseKey] ?: seed.defaultCode
            val key = currentKey(seed, overrides)
            EcommerceShopOption(
                shopKey = key,
                platform = seed.platform,
                shopName = seed.shopName,
                shopCode = code,
                builtin = true,
                sortOrder = sorts[key]
            )
        }
    }

    fun customShops(): List<EcommerceShopOption> {
        val sorts = sortOrderMap()
        return customMapper.selectList(
            QueryWrapper<EcommerceCustomShopEntity>().orderByAsc("platform").orderByAsc("id")
        ).map { entity -> toOption(entity, sorts[keyOf(entity)]) }
    }

    private fun sortOrderMap(): Map<String, Int> =
        sortMapper.selectList(null).associate { it.shopKey to it.sortOrder }

    fun customKeys(): Set<String> = customShops().map { it.shopKey }.toSet()

    /** 唯品会主仓（含线下款）店铺唯一键，日报表据此拆分自营/合作 */
    fun vipMainShopKey(): String =
        builtinShops().first { it.platform == PLATFORM_VIP && it.shopName == VIP_MAIN_NAME }.shopKey

    fun findShop(shopKey: String): EcommerceShopOption? =
        list().firstOrNull { it.shopKey == shopKey.trim() }

    /** 按全局唯一的店铺代号查找 */
    fun findByCode(shopCode: String): EcommerceShopOption? =
        list().firstOrNull { it.shopCode == shopCode.trim() }

    /** 店铺日销允许全部已注册店铺（内置店铺导入值会覆盖日报表中的平台数据） */
    fun requireShop(shopKey: String): EcommerceShopOption =
        findShop(shopKey) ?: throw IllegalArgumentException("店铺不存在：${shopKey.trim()}")

    fun exists(shopKey: String): Boolean = list().any { it.shopKey == shopKey.trim() }

    @Transactional
    fun create(request: EcommerceShopSaveRequest): EcommerceShopOption {
        val platform = normalizePlatform(request.platform)
        val name = normalizeName(request.shopName)
        val code = normalizeCode(request.shopCode)
        ensureCodeAvailable(code, excludeId = null)
        val entity = EcommerceCustomShopEntity(
            platform = platform,
            shopName = name,
            shopCode = code
        )
        customMapper.insert(entity)
        request.sortOrder?.let { saveSortOrder(keyOf(entity), it) }
        return toOption(entity, request.sortOrder)
    }

    @Transactional
    fun update(id: Long, request: EcommerceShopSaveRequest): EcommerceShopOption {
        require(id > 0) { "ID 不合法" }
        val existing = customMapper.selectById(id)
            ?: throw IllegalArgumentException("店铺不存在：$id")
        val platform = normalizePlatform(request.platform)
        val name = normalizeName(request.shopName)
        val code = normalizeCode(request.shopCode)
        ensureCodeAvailable(code, excludeId = id)

        val oldKey = keyOf(existing)
        existing.platform = platform
        existing.shopName = name
        existing.shopCode = code
        customMapper.updateById(existing)

        val newKey = keyOf(existing)
        migrateShopKey(oldKey, newKey)
        saveSortOrder(newKey, request.sortOrder)
        return toOption(existing, request.sortOrder)
    }

    /** 修改内置店铺代号：代号变化时同步迁移日销与月度目标 */
    @Transactional
    fun updateBuiltinCode(request: EcommerceBuiltinShopCodeRequest): EcommerceShopOption {
        val shopKey = request.shopKey.trim()
        require(shopKey.isNotEmpty()) { "店铺唯一键不能为空" }
        val code = normalizeCode(request.shopCode)
        val overrides = codeOverrides()
        val seed = builtinSeeds().firstOrNull { currentKey(it, overrides) == shopKey }
            ?: throw IllegalArgumentException("内置店铺不存在")

        val oldKey = currentKey(seed, overrides)
        val newKey = keyOf(seed.platform, code)
        val occupied = (builtinShops().filter { it.shopKey != oldKey } + customShops())
            .any { it.shopCode == code }
        require(!occupied) { "店铺代号「$code」已被其他店铺占用，所有店铺代号必须唯一" }

        migrateShopKey(oldKey, newKey)

        val existing = builtinCodeMapper.selectOne(
            QueryWrapper<EcommerceBuiltinShopCodeEntity>().eq("base_key", seed.baseKey)
        )
        if (code == seed.defaultCode) {
            if (existing != null) builtinCodeMapper.deleteById(existing.id!!)
        } else if (existing == null) {
            builtinCodeMapper.insert(
                EcommerceBuiltinShopCodeEntity(baseKey = seed.baseKey, shopCode = code)
            )
        } else {
            existing.shopCode = code
            builtinCodeMapper.updateById(existing)
        }

        saveSortOrder(newKey, request.sortOrder)
        return builtinShops().first { it.shopKey == newKey }
    }

    /** sortOrder 为 null 表示清除排序，店铺回到“未设置”并排在最后 */
    private fun saveSortOrder(shopKey: String, sortOrder: Int?) {
        val existing = sortMapper.selectOne(
            QueryWrapper<EcommerceShopSortEntity>().eq("shop_key", shopKey)
        )
        if (sortOrder == null) {
            if (existing != null) sortMapper.deleteById(existing.id!!)
            return
        }
        if (existing == null) {
            sortMapper.insert(EcommerceShopSortEntity(shopKey = shopKey, sortOrder = sortOrder))
        } else {
            existing.sortOrder = sortOrder
            sortMapper.updateById(existing)
        }
    }

    private fun migrateShopKey(oldKey: String, newKey: String) {
        if (oldKey == newKey) return
        dailyMapper.update(
            null,
            UpdateWrapper<EcommerceShopDailyEntity>()
                .eq("shop_key", oldKey)
                .set("shop_key", newKey)
        )
        targetMapper.update(
            null,
            UpdateWrapper<EcommerceShopTargetEntity>()
                .eq("shop_key", oldKey)
                .set("shop_key", newKey)
        )
        sortMapper.update(
            null,
            UpdateWrapper<EcommerceShopSortEntity>()
                .eq("shop_key", oldKey)
                .set("shop_key", newKey)
        )
    }

    @Transactional
    fun delete(id: Long) {
        require(id > 0) { "ID 不合法" }
        val existing = customMapper.selectById(id) ?: return
        val key = keyOf(existing)
        dailyMapper.delete(QueryWrapper<EcommerceShopDailyEntity>().eq("shop_key", key))
        targetMapper.delete(QueryWrapper<EcommerceShopTargetEntity>().eq("shop_key", key))
        sortMapper.delete(QueryWrapper<EcommerceShopSortEntity>().eq("shop_key", key))
        customMapper.deleteById(id)
    }

    fun keyOf(platform: String, shopCode: String): String = "$platform$KEY_SEPARATOR$shopCode"

    private fun keyOf(shop: EcommerceCustomShopEntity): String =
        keyOf(shop.platform, shop.shopCode)

    private fun toOption(entity: EcommerceCustomShopEntity, sortOrder: Int?) = EcommerceShopOption(
        shopKey = keyOf(entity),
        platform = entity.platform,
        shopName = entity.shopName,
        shopCode = entity.shopCode,
        builtin = false,
        customId = entity.id,
        sortOrder = sortOrder
    )

    private fun normalizePlatform(value: String): String {
        val platform = value.trim().lowercase()
        require(platform.isNotEmpty()) { "平台不能为空" }
        require(platform.length <= 32) { "平台代码过长" }
        return platform
    }

    private fun normalizeName(value: String): String {
        val name = value.trim()
        require(name.isNotEmpty()) { "店铺名称不能为空" }
        require(name.length <= 128) { "店铺名称不能超过 128 个字符" }
        return name
    }

    private fun normalizeCode(value: String): String {
        val code = value.trim()
        require(code.isNotEmpty()) { "店铺代号不能为空" }
        require(code.length <= MAX_CODE_LENGTH) { "店铺代号不能超过 $MAX_CODE_LENGTH 个字符" }
        return code
    }

    /** 店铺代号跨平台全局唯一：日销与目标导入都以代号定位店铺 */
    private fun ensureCodeAvailable(code: String, excludeId: Long?) {
        val occupiedByBuiltin = builtinShops().any { it.shopCode == code }
        val occupiedByCustom = customMapper.selectCount(
            QueryWrapper<EcommerceCustomShopEntity>()
                .eq("shop_code", code)
                .ne(excludeId != null, "id", excludeId)
        ) > 0
        require(!occupiedByBuiltin && !occupiedByCustom) {
            "店铺代号「$code」已被其他店铺占用，所有店铺代号必须唯一"
        }
    }
}
