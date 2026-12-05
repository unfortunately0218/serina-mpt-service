package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.soofashion.mpts.module.product.dao.ProductShopShelfMapper
import com.soofashion.mpts.module.product.entity.ProductShopShelfEntity
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

/**
 * 前端商城上架 SKU（product_shop_shelf）
 *
 * 商城上架状态与唯品会 SKU 状态（product_sku.status）互不影响；
 * 商品列表按款批量上架/下架，落库粒度仍是 SKU。
 */
@Service
class ProductShopShelfService(
    private val shopShelfMapper: ProductShopShelfMapper,
    private val productSkuService: ProductSkuService
) {

    /**
     * 批量统计各款（osn）在商城已上架的 SKU 数，按 osn 映射
     */
    fun countOnShelfByOsns(osns: Collection<String>): Map<String, Int> {
        val codes = osns.filter { it.isNotBlank() }.distinct()
        if (codes.isEmpty()) return emptyMap()
        return shopShelfMapper.selectList(
            QueryWrapper<ProductShopShelfEntity>()
                .select("osn")
                .`in`("osn", codes)
                .eq("shelf_status", 1)
        ).groupingBy { it.osn }.eachCount()
    }

    /**
     * 整款上架/下架：为该款全部 SKU 写入商城上架状态
     *
     * @return 操作后的款级商城状态：0-全部下架，1-全部上架
     */
    @Transactional
    fun setStyleShelf(osn: String, enabled: Boolean): Int {
        val code = osn.trim()
        if (code.isEmpty()) throw IllegalArgumentException("款号不能为空")
        val skus = productSkuService.listByProduct(code)
        if (skus.isEmpty()) throw IllegalArgumentException("该款没有 SKU，无法设置商城上架状态")

        val status = if (enabled) 1 else 0
        val existing = shopShelfMapper.selectList(
            QueryWrapper<ProductShopShelfEntity>().eq("osn", code)
        ).associateBy { it.skuId }
        val now = LocalDateTime.now()

        skus.forEach { sku ->
            val skuId = sku.id ?: return@forEach
            val row = existing[skuId]
            if (row == null) {
                shopShelfMapper.insert(
                    ProductShopShelfEntity(
                        osn = code,
                        msn = sku.msn,
                        skuId = skuId,
                        barcode = sku.barcode,
                        shelfStatus = status,
                        createTime = now,
                        updateTime = now
                    )
                )
            } else if (row.shelfStatus != status) {
                shopShelfMapper.update(
                    null,
                    UpdateWrapper<ProductShopShelfEntity>()
                        .eq("id", row.id)
                        .set("shelf_status", status)
                        .set("update_time", now)
                )
            }
        }
        return status
    }

    /**
     * 商品删除时清理该款商城上架记录
     */
    fun deleteByOsns(osns: Collection<String>): Int {
        val codes = osns.filter { it.isNotBlank() }.distinct()
        if (codes.isEmpty()) return 0
        return shopShelfMapper.delete(
            QueryWrapper<ProductShopShelfEntity>().`in`("osn", codes)
        )
    }

    /**
     * SKU 删除时清理对应商城上架记录
     */
    fun deleteBySkuId(skuId: Long): Int =
        shopShelfMapper.delete(
            QueryWrapper<ProductShopShelfEntity>().eq("sku_id", skuId)
        )
}
