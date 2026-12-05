package com.soofashion.mpts.module.product.service

import com.soofashion.mpts.module.product.dao.ProductSalesStatsMapper
import com.soofashion.mpts.module.product.dto.ProductSalesStatsRow
import com.soofashion.mpts.module.product.vo.PlatformSalesVO
import com.soofashion.mpts.module.product.vo.ProductSalesVO
import org.springframework.stereotype.Service
import java.time.LocalDate

/**
 * 商品列表近 7/30 天销量统计（只读，按款号 osn 聚合）。
 */
@Service
class ProductSalesStatsService(
    private val mapper: ProductSalesStatsMapper
) {

    /**
     * 批量查询各款（osn）近 7/30 天销量，按平台拆分。
     * 唯品会窗口以罗盘最新统计日为锚点，爱库存窗口以今天为锚点。
     */
    fun statsByOsn(osns: Collection<String>): Map<String, ProductSalesVO> {
        val codes = osns.filter { it.isNotBlank() }.distinct()
        if (codes.isEmpty()) return emptyMap()

        val today = LocalDate.now()
        val aikucunStart30 = today.minusDays(DAYS_30 - 1)
        val aikucunStart7 = today.minusDays(DAYS_7 - 1)
        val aikucunMap = mapper.selectAikucunQuantities(
            codes,
            aikucunStart7.atStartOfDay(),
            aikucunStart30.atStartOfDay(),
            today.plusDays(1).atStartOfDay()
        ).associateBy { it.code }

        // 唯品会/爱库存以外的平台走聚水潭订单；口径见 Mapper 注释，按平台站点分组
        val jstMap = mapper.selectJstQuantities(
            codes,
            aikucunStart7.atStartOfDay(),
            aikucunStart30.atStartOfDay(),
            today.plusDays(1).atStartOfDay()
        ).groupBy { it.code }

        val latestCompassDate = mapper.selectLatestCompassDate()
        val compassMap = if (latestCompassDate == null) emptyMap() else mapper.selectCompassQuantities(
            codes,
            latestCompassDate.minusDays(DAYS_7 - 1),
            latestCompassDate.minusDays(DAYS_30 - 1),
            latestCompassDate
        ).associateBy { it.code }

        return codes.associateWith { code ->
            val vip = compassMap[code]
            val aikucun = aikucunMap[code]
            val jstRows = jstMap[code].orEmpty()
            val platforms = buildList {
                if (vip != null && (vip.quantity7d > 0 || vip.quantity30d > 0)) {
                    add(PlatformSalesVO(PLATFORM_VIP, "", vip.quantity7d, vip.quantity30d))
                }
                if (aikucun != null && (aikucun.quantity7d > 0 || aikucun.quantity30d > 0)) {
                    add(PlatformSalesVO(PLATFORM_AIKUCUN, "", aikucun.quantity7d, aikucun.quantity30d))
                }
                // 聚水潭口径：唯品会/爱库存之外按店铺拆分，列表可精确到具体店铺
                jstRows
                    .filter { it.quantity7d > 0 || it.quantity30d > 0 }
                    .sortedWith(compareByDescending<ProductSalesStatsRow> { it.quantity30d }.thenByDescending { it.quantity7d })
                    .forEach {
                        add(
                            PlatformSalesVO(
                                platform = it.platform.ifBlank { PLATFORM_OTHER },
                                shopName = shopLabel(it.platform, it.shopName),
                                quantity7d = it.quantity7d,
                                quantity30d = it.quantity30d
                            )
                        )
                    }
            }
            ProductSalesVO(
                quantity7d = platforms.sumOf { it.quantity7d },
                quantity30d = platforms.sumOf { it.quantity30d },
                platforms = platforms
            )
        }
    }

    /** 唯品会、爱库存按平台汇总，其余平台精确到店铺名称 */
    private fun shopLabel(platform: String, shopName: String): String {
        if (platform == PLATFORM_VIP || platform == PLATFORM_AIKUCUN) return ""
        return shopName.trim()
    }

    private companion object {
        const val DAYS_7 = 7L
        const val DAYS_30 = 30L
        const val PLATFORM_VIP = "唯品会"
        const val PLATFORM_AIKUCUN = "爱库存"
        const val PLATFORM_OTHER = "其他平台"
    }
}
