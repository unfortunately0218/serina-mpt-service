package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.soofashion.mpts.module.product.dao.ProductImageMapper
import com.soofashion.mpts.module.product.dto.ImageAddDTO
import com.soofashion.mpts.module.product.dto.ImageUpdateDTO
import com.soofashion.mpts.module.product.entity.ProductImageEntity
import com.soofashion.mpts.module.product.entity.ProductImageEntity.ImageType
import com.soofashion.mpts.module.storage.service.ExternalResourceIngestService
import com.soofashion.mpts.module.storage.service.FileStorageService
import org.springframework.stereotype.Service
import java.time.LocalDateTime

/**
 * 商品图片服务（product_image）
 *
 * 图片类型：列表图/透明图（每商品 1 张，按 osn+msn 组合判定）、主图/详情图/吊牌图（多张）。
 * DB 统一存 storage key；前端上传回传的是完整 URL，写入前经 [FileStorageService.normalizeKey] 归一化；
 * 外链图片先下载入自有存储再落库，数据库不保存 http(s) 外链。
 */
@Service
class ProductImageService(
    private val productImageMapper: ProductImageMapper,
    private val fileStorageService: FileStorageService,
    private val externalResourceIngestService: ExternalResourceIngestService
) {

    /**
     * 添加图片，返回图片ID
     */
    fun add(request: ImageAddDTO): Long {
        if (request.url.isBlank()) throw IllegalArgumentException("图片链接(url)不能为空")
        if (request.osn.isBlank() && request.msn.isNullOrBlank()) {
            throw IllegalArgumentException("款号(osn)和货号(msn)至少提供一个")
        }
        checkSingleLimit(request.osn, request.msn, request.imageType, excludeId = null)

        val entity = ProductImageEntity(
            osn = request.osn.trim(),
            msn = request.msn?.trim(),
            imageType = request.imageType,
            url = storageKeyOf(request.url, "system"),
            position = request.position,
            createTime = LocalDateTime.now(),
            creator = "system"
        )
        productImageMapper.insert(entity)
        return entity.id ?: throw IllegalStateException("图片ID生成失败")
    }

    /**
     * 更新图片（url / 类型 / 排序 / 归属msn，未传字段不修改）
     *
     * 归属变更：request.msnChanged=true 时按新 msn 归一化（空串→null=款级），并以【新 msn、新 imageType】
     * 重新校验单图限制；osn 始终不变。使用 UpdateWrapper 显式 set，以便在置空 msn 时写入 NULL
     * （updateById 默认策略会忽略 null 字段）。
     */
    fun update(id: Long, request: ImageUpdateDTO): Boolean {
        val exist = getById(id) ?: throw IllegalArgumentException("图片不存在：$id")
        val newType = request.imageType ?: exist.imageType
        val newMsn = if (request.msnChanged) {
            val v = request.msn?.trim()
            if (v.isNullOrBlank()) null else v
        } else {
            exist.msn
        }
        checkSingleLimit(exist.osn, newMsn, newType, excludeId = id)

        val wrapper = UpdateWrapper<ProductImageEntity>().eq("id", id)
        wrapper.set("image_type", newType.value)
        wrapper.set("msn", newMsn)
        request.url?.trim()?.let { wrapper.set("url", storageKeyOf(it, "system")) }
        request.position?.let { wrapper.set("position", it) }
        return productImageMapper.update(null, wrapper) > 0
    }

    /**
     * 按 ID 查询图片
     */
    fun getById(id: Long): ProductImageEntity? {
        return productImageMapper.selectById(id)
    }

    /** 外链先下载入自有存储，数据库只保存存储 key；自有存储 URL 仅归一化为 key */
    private fun storageKeyOf(raw: String, creator: String): String {
        val key = fileStorageService.normalizeKey(raw.trim())
        return if (externalResourceIngestService.isExternal(key)) {
            externalResourceIngestService.ingestImage(key, "product-image", creator)
        } else {
            key
        }
    }

    /**
     * 删除图片
     */
    fun delete(id: Long): Boolean {
        getById(id) ?: throw IllegalArgumentException("图片不存在：$id")
        return productImageMapper.deleteById(id) > 0
    }

    /**
     * 查询某商品（款/货）的全部图片（按 position 升序）
     */
    fun listByProduct(osn: String?, msn: String?): List<ProductImageEntity> {
        val wrapper = QueryWrapper<ProductImageEntity>()
            .eq(!osn.isNullOrBlank(), "osn", osn?.trim())
            .eq(!msn.isNullOrBlank(), "msn", msn?.trim())
            .orderByAsc("position")
            .orderByAsc("id")
        return productImageMapper.selectList(wrapper)
    }

    /**
     * 批量查询多个款号的列表图（避免列表场景 N+1）
     */
    fun listListImagesByOsns(osns: Collection<String>): List<ProductImageEntity> {
        val distinctOsns = osns.filter { it.isNotBlank() }.distinct()
        if (distinctOsns.isEmpty()) return emptyList()
        return productImageMapper.selectList(
            QueryWrapper<ProductImageEntity>()
                .`in`("osn", distinctOsns)
                .eq("image_type", ImageType.LIST)
                .orderByAsc("position")
                .orderByAsc("id")
        )
    }

    /**
     * 批量查询多个款号指定类型的图片（吊牌图作为资质标签的自动回退）
     */
    fun listByOsnsAndType(osns: Collection<String>, type: ImageType): List<ProductImageEntity> {
        val distinctOsns = osns.filter { it.isNotBlank() }.distinct()
        if (distinctOsns.isEmpty()) return emptyList()
        return productImageMapper.selectList(
            QueryWrapper<ProductImageEntity>()
                .`in`("osn", distinctOsns)
                .eq("image_type", type)
                .orderByAsc("position")
                .orderByAsc("id")
        )
    }

    /**
     * 批量查询多个款号的封面图（商品列表用）：
     * 优先 image_type=list（唯品会 50 号列表图，position 最小、id 次之），
     * 没有列表图再回退 main 主图。
     */
    fun listCoverByOsns(osns: Collection<String>): List<ProductImageEntity> {
        val distinctOsns = osns.filter { it.isNotBlank() }.distinct()
        if (distinctOsns.isEmpty()) return emptyList()
        val all = productImageMapper.selectList(
            QueryWrapper<ProductImageEntity>()
                .`in`("osn", distinctOsns)
                .`in`("image_type", listOf(ImageType.MAIN.value, ImageType.LIST.value))
                .orderByAsc("position")
                .orderByAsc("id")
        )
        return all.groupBy { it.osn }.mapValues { (_, list) ->
            list.firstOrNull { it.imageType == ImageType.LIST } ?: list.first()
        }.values.toList()
    }

    /**
     * 按货号取列表图（价格体系这类货号维度列表用）
     *
     * 取图优先级：该货号的列表图 → 该货号主图 → 该款任意列表图/主图（兜底）。
     * 历史数据的图片可能没写 msn，按 URL 里的货号段归属，规则与单图校验一致。
     */
    fun listCoverByMsns(msnToOsn: Map<String, String>): Map<String, ProductImageEntity> {
        val msns = msnToOsn.keys.filter { it.isNotBlank() }.distinct()
        if (msns.isEmpty()) return emptyMap()
        val osns = msnToOsn.values.filter { it.isNotBlank() }.distinct()

        val byOsn = productImageMapper.selectList(
            QueryWrapper<ProductImageEntity>()
                .`in`("osn", osns)
                .`in`("image_type", listOf(ImageType.MAIN.value, ImageType.LIST.value))
                .orderByAsc("position")
                .orderByAsc("id")
        ).groupBy { it.osn }

        val result = mutableMapOf<String, ProductImageEntity>()
        byOsn.forEach { (osn, images) ->
            val msnGroups = images.groupBy { row ->
                row.msn?.trim()?.takeIf { it.isNotBlank() } ?: msnFromUrl(osn, row.url)
            }
            val styleLevel = msnGroups[null].orEmpty()
            msnToOsn.forEach { (msn, msnOsn) ->
                if (msnOsn != osn || result.containsKey(msn)) return@forEach
                val own = msnGroups[msn].orEmpty()
                val pick = own.firstOrNull { it.imageType == ImageType.LIST }
                    ?: own.firstOrNull()
                    ?: styleLevel.firstOrNull { it.imageType == ImageType.LIST }
                    ?: styleLevel.firstOrNull()
                if (pick != null) result[msn] = pick
            }
        }
        return result
    }

    /**
     * 校验单图类型（列表图/透明图）每个商品（osn + msn 组合）最多 1 张。
     * 历史导入数据的 msn 可能为空、实际归属由 URL 目录体现（与前端的 effectiveMsn 规则一致），
     * 校验时按「msn 优先，否则从 URL 推导」判断，避免不同颜色被误判为重复。
     */
    private fun checkSingleLimit(osn: String, msn: String?, imageType: ImageType, excludeId: Long?) {
        if (!imageType.single) return
        if (osn.isBlank()) {
            throw IllegalArgumentException("单图类型（${imageType.desc}）必须归属到款号(osn)")
        }
        val normalizedOsn = osn.trim()
        val targetMsn = msn?.trim()?.takeIf { it.isNotBlank() }
        val rows = productImageMapper.selectList(
            QueryWrapper<ProductImageEntity>()
                .eq("osn", normalizedOsn)
                .eq("image_type", imageType)
                .ne(excludeId != null, "id", excludeId)
        )
        val conflicted = rows.any { row ->
            val existingMsn = row.msn?.trim()?.takeIf { it.isNotBlank() }
                ?: msnFromUrl(normalizedOsn, row.url)
            existingMsn == targetMsn
        }
        if (conflicted) {
            throw IllegalArgumentException(
                "该商品(osn=$normalizedOsn, msn=${targetMsn ?: "null"})的${imageType.desc}已存在，最多 1 张"
            )
        }
    }

    /** 与前端 effectiveMsn 一致：定位 osn 段，其后至少还有文件段时取下一段作为货号 */
    private fun msnFromUrl(osn: String, url: String?): String? {
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty()) return null
        var segs = (FULL_URL_PREFIX.find(raw)?.groupValues?.get(1) ?: raw)
            .split('/', '\\')
            .filter { it.isNotBlank() }
        if (segs.firstOrNull() == "uploads") segs = segs.drop(1)
        val osnIdx = segs.indexOf(osn)
        if (osnIdx < 0) return null
        val after = segs.drop(osnIdx + 1)
        return if (after.size >= 2) after[0] else null
    }

    companion object {
        private val FULL_URL_PREFIX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://[^/\\\\]*(.*)$")
    }
}
