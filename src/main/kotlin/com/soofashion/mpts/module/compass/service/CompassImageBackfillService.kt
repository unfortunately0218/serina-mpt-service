package com.soofashion.mpts.module.compass.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.compass.dao.CompassSkuSalesMapper
import com.soofashion.mpts.module.product.dao.ProductImageMapper
import com.soofashion.mpts.module.product.dao.ProductMapper
import com.soofashion.mpts.module.product.entity.ProductEntity
import com.soofashion.mpts.module.product.entity.ProductImageEntity
import com.soofashion.mpts.module.product.entity.ProductImageEntity.ImageType
import com.soofashion.mpts.module.storage.service.ExternalResourceIngestService
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.LocalDateTime
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * 罗盘导入后置任务：货号商品列表图回填
 *
 * 规则：
 * 1. 只处理本次导入批次（batch_no）里的货号；
 * 2. 系统中该货号没有列表图（也没有主图可回退）时才回填；
 * 3. 图片取罗盘明细里的唯品会商品图片，去掉 `_420_531` 这类缩略后缀还原原图；
 * 4. 外链先下载入自有存储，落库为 product_image（image_type=list，position=50），按货号（msn）归属。
 *
 * 跑在 MQ worker 线程，不占用导入任务与 HTTP 请求。
 */
@Service
class CompassImageBackfillService(
    private val compassMapper: CompassSkuSalesMapper,
    private val productMapper: ProductMapper,
    private val productImageMapper: ProductImageMapper,
    private val externalResourceIngestService: ExternalResourceIngestService
) {

    private val log = LoggerFactory.getLogger(CompassImageBackfillService::class.java)

    companion object {
        /** 唯品会缩略图后缀，去掉后即为原图 */
        private const val THUMB_SUFFIX = "_420_531"

        /** 列表图排序号（与唯品会 50 号列表图一致） */
        private const val LIST_IMAGE_POSITION = 50
    }

    /**
     * 按导入批次回填商品列表图
     *
     * @return 新插入的列表图数量
     */
    fun backfill(batchNo: String): Int {
        if (batchNo.isBlank()) return 0
        val rows = compassMapper.selectBatchMsnImages(batchNo)
        if (rows.isEmpty()) return 0

        val osns = rows.mapNotNull { it["osn"]?.toString()?.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (osns.isEmpty()) return 0

        // 只处理系统中真实存在的款（款号按大小写不敏感比对，兼容历史数据）
        val canonicalOsns = productMapper.selectList(
            QueryWrapper<ProductEntity>().select("osn").`in`("osn", osns)
        ).map { it.osn }.filter { it.isNotBlank() }.distinct()
        if (canonicalOsns.isEmpty()) return 0
        val canonicalByKey = canonicalOsns.associateBy { osnKey(it) }

        // 已有列表图 / 主图（商品列表在无列表图时会回退主图，回退后也不应被覆盖）
        val existingImages = productImageMapper.selectList(
            QueryWrapper<ProductImageEntity>()
                .`in`("osn", canonicalOsns)
                .`in`("image_type", listOf(ImageType.LIST.value, ImageType.MAIN.value))
        )
        // 款级图（msn 为空）覆盖整款
        val coveredOsns = existingImages
            .filter { it.msn.isNullOrBlank() }
            .map { osnKey(it.osn) }
            .toSet()
        // 货号级图只覆盖该货号
        val coveredKeys = existingImages
            .mapNotNull { image ->
                image.msn?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let { "${osnKey(image.osn)}|${msnKey(it)}" }
            }
            .toSet()

        val pending = mutableListOf<Triple<String, String, String>>() // osn, msn, 外链原图
        rows.forEach { row ->
            val osnRaw = row["osn"]?.toString()?.trim().orEmpty()
            val msn = row["msn"]?.toString()?.trim().orEmpty()
            val rawUrl = row["image_url"]?.toString()?.trim().orEmpty()
            if (osnRaw.isEmpty() || msn.isEmpty() || rawUrl.isEmpty()) return@forEach
            // 落库用商品表里的款号，保证与商品/图片记录口径一致
            val osn = canonicalByKey[osnKey(osnRaw)] ?: return@forEach
            if (osnKey(osn) in coveredOsns || "${osnKey(osn)}|${msnKey(msn)}" in coveredKeys) return@forEach

            val url = toOriginalUrl(rawUrl)
            if (url.isEmpty()) return@forEach
            pending += Triple(osn, msn, url)
        }
        if (pending.isEmpty()) return 0

        // 外链下载入自有存储（限并发，避免导入后置任务串行拖长）
        var created = 0
        val executor = Executors.newFixedThreadPool(4) { runnable ->
            Thread(runnable, "compass-image-ingest").apply { isDaemon = true }
        }
        try {
            val futures = pending.map { (osn, msn, url) ->
                executor.submit(Callable {
                    runCatching {
                        val key = externalResourceIngestService.ingestImage(
                            url, "product-image", "compass-backfill"
                        )
                        ProductImageEntity(
                            osn = osn,
                            msn = msn,
                            imageType = ImageType.LIST,
                            url = key,
                            position = LIST_IMAGE_POSITION,
                            createTime = LocalDateTime.now(),
                            creator = "compass-backfill"
                        )
                    }.onFailure {
                        log.warn("列表图外链入库失败 osn={} url={}: {}", osn, url.take(200), it.message)
                    }.getOrNull()
                })
            }
            futures.forEach { future ->
                val entity = runCatching { future.get() }.getOrNull() ?: return@forEach
                productImageMapper.insert(entity)
                created++
            }
        } finally {
            executor.shutdown()
        }
        if (created > 0) {
            log.info("批次 {} 商品列表图回填完成，新增 {} 张", batchNo, created)
        }
        return created
    }

    /**
     * 唯品会缩略图地址还原为原图：
     * `https://a.vpimg2.com/upload/xx.jpg_420_531` -> `https://a.vpimg2.com/upload/xx.jpg`
     */
    private fun toOriginalUrl(raw: String): String {
        var url = raw.replace(THUMB_SUFFIX, "").trim()
        if (url.isEmpty()) return ""
        // 协议相对地址补全为 https
        if (url.startsWith("//")) url = "https:$url"
        return url
    }

    private fun osnKey(value: String?): String = value?.trim().orEmpty().uppercase()

    private fun msnKey(value: String?): String = value?.trim().orEmpty().uppercase()
}
