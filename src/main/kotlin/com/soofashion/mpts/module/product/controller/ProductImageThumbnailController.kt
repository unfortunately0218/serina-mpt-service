package com.soofashion.mpts.module.product.controller

import com.soofashion.mpts.module.product.service.ProductImageThumbnailService
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Duration

/**
 * 商品图片缩略图（公开访问，供列表 <img> 直接请求）
 *
 * 挂在 /uploads 路径下，复用静态图片的公开访问与拦截器放行配置。
 */
@RestController
@RequestMapping("/uploads/thumb")
class ProductImageThumbnailController(
    private val productImageThumbnailService: ProductImageThumbnailService
) {

    @GetMapping
    fun thumbnail(
        @RequestParam(required = false) key: String? = null,
        /** 外链图片（唯品会 CDN）压缩：与 key 二选一 */
        @RequestParam(required = false) url: String? = null,
        @RequestParam(defaultValue = "190") width: Int,
        @RequestParam(defaultValue = "240") height: Int,
        @RequestParam(required = false) v: String? = null
    ): ResponseEntity<ByteArray> {
        if (width !in MIN_SIZE..MAX_SIZE || height !in MIN_SIZE..MAX_SIZE) {
            return ResponseEntity.badRequest().build()
        }
        val bytes = when {
            !url.isNullOrBlank() -> productImageThumbnailService.thumbnailFromUrl(url, width, height)
            !key.isNullOrBlank() -> productImageThumbnailService.thumbnail(key, width, height, v)
            else -> null
        } ?: return ResponseEntity.notFound().build()
        return ResponseEntity.ok()
            .contentType(MediaType.IMAGE_JPEG)
            .cacheControl(CacheControl.maxAge(Duration.ofDays(30)).cachePublic())
            .body(bytes)
    }

    companion object {
        private const val MIN_SIZE = 16
        private const val MAX_SIZE = 512
    }
}
