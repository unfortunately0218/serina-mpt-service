package com.soofashion.mpts.module.storage.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.soofashion.mpts.module.product.dao.ProductImageMapper
import com.soofashion.mpts.module.product.entity.ProductImageEntity
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * 存量外链图片修复：把 product_image 中的 http(s) 外链逐批下载入自有存储并替换为存储 key。
 * 分批调用，避免单个请求长时间占用；失败行保持原状，便于重试。
 */
@Service
class ExternalImageRepairService(
    private val productImageMapper: ProductImageMapper,
    private val externalResourceIngestService: ExternalResourceIngestService,
    private val fileStorageService: FileStorageService
) {

    private val log = LoggerFactory.getLogger(ExternalImageRepairService::class.java)

    data class ConvertResult(
        val converted: Int,
        val failed: Int,
        val remaining: Long,
        val errors: List<String>
    )

    fun countExternal(): Long = productImageMapper.selectCount(externalWrapper())

    fun convert(limit: Int): ConvertResult {
        val size = limit.coerceIn(1, 200)
        val rows = productImageMapper.selectList(externalWrapper().last("LIMIT $size"))
        if (rows.isEmpty()) return ConvertResult(0, 0, 0, emptyList())

        var converted = 0
        val errors = mutableListOf<String>()
        val executor = Executors.newFixedThreadPool(4) { runnable ->
            Thread(runnable, "external-image-repair").apply { isDaemon = true }
        }
        try {
            val futures = rows.map { row ->
                val id = row.id
                val url = row.url
                executor.submit(Callable {
                    if (id == null) return@Callable false
                    val result = runCatching {
                        val key = fileStorageService.normalizeKey(url)
                        if (key != url) key
                        else externalResourceIngestService.ingestImage(url, "product-image", "external-repair")
                    }
                    result.onSuccess { key ->
                        productImageMapper.update(
                            null,
                            UpdateWrapper<ProductImageEntity>().eq("id", id).set("url", key)
                        )
                    }.onFailure {
                        log.warn("外链图片转存失败 id={} url={}: {}", id, url.take(200), it.message)
                        synchronized(errors) {
                            if (errors.size < 10) errors += "id=$id：${it.message}"
                        }
                    }
                    result.isSuccess
                })
            }
            futures.forEach { if (runCatching { it.get() }.getOrDefault(false)) converted++ }
        } finally {
            executor.shutdown()
        }

        return ConvertResult(
            converted = converted,
            failed = rows.size - converted,
            remaining = countExternal(),
            errors = errors
        )
    }

    private fun externalWrapper(): QueryWrapper<ProductImageEntity> =
        QueryWrapper<ProductImageEntity>().and {
            it.likeRight("url", "http://").or().likeRight("url", "https://")
        }
}
