package com.soofashion.mpts.module.aikucun.service

import com.soofashion.mpts.module.aikucun.client.AikucunApiException
import com.soofashion.mpts.module.aikucun.client.AikucunClient
import com.soofashion.mpts.module.aikucun.config.AikucunConfigStore
import com.soofashion.mpts.module.storage.service.FileStorageService
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.concurrent.ConcurrentHashMap

/**
 * 图片服务：对每张本地图用 FileStorageService.open(normalizeKey(url)) 读字节，
 * 上传 aikucun.product.image.upload(id=20)，按 (env, normalizeKey, sceneName, fileTag) 缓存 fileId。
 *
 * sceneName：主图/列表/透明/色号图 -> mainpic；详情 -> detailpic；吊牌 swingTag -> mainpic。
 */
@Service
class AikucunImageService(
    private val client: AikucunClient,
    private val cfg: AikucunConfigStore,
    private val fileStorageService: FileStorageService
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private val fileIdCache = ConcurrentHashMap<String, String>()

    fun sceneNameFor(imageType: String): String = when (imageType) {
        "detail" -> "detailpic"
        else -> "mainpic"
    }

    /** 上传并返回平台 fileId（resourceId）；带进程内缓存 */
    fun upload(localUrl: String, sceneName: String, fileTag: String? = null, accessToken: String? = null): String {
        val key = fileStorageService.normalizeKey(localUrl)
        val cacheKey = "${cfg.env()}|$key|$sceneName|${fileTag ?: ""}"
        fileIdCache[cacheKey]?.let { return it }

        val bytes = fileStorageService.open(key).use { it.readBytes() }
        val fileName = key.substringAfterLast('/').ifBlank { "image.jpg" }
        val node = client.multipartUpload(
            interfaceName = "aikucun.product.image.upload",
            fileName = fileName,
            bytes = bytes,
            contentType = contentTypeOf(fileName),
            sceneName = sceneName,
            fileTag = fileTag,
            accessToken = accessToken
        )
        val fileId = node.get("data")?.get("fileId")?.asText()
            ?: throw AikucunApiException("aikucun.product.image.upload", null, "未返回 fileId", node.toString())
        fileIdCache[cacheKey] = fileId
        return fileId
    }

    /** preflight 用：仅校验本地图可读，不上传 */
    fun readable(localUrl: String): Boolean = runCatching {
        val key = fileStorageService.normalizeKey(localUrl)
        fileStorageService.open(key).use { it.available() > 0 }
    }.getOrElse {
        log.warn("本地图片读取失败 url={}: {}", localUrl, it.message)
        false
    }

    private fun contentTypeOf(fileName: String): String = when (fileName.substringAfterLast('.').lowercase()) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        else -> "image/jpeg"
    }
}
