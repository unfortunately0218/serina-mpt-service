package com.soofashion.mpts.module.aikucun.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.aikucun.dao.AikucunForbiddenWordMapper
import com.soofashion.mpts.module.aikucun.dto.ForbiddenBatchInput
import com.soofashion.mpts.module.aikucun.dto.ForbiddenCheckResult
import com.soofashion.mpts.module.aikucun.dto.ForbiddenImageHit
import com.soofashion.mpts.module.aikucun.dto.ForbiddenTextHit
import com.soofashion.mpts.module.aikucun.dto.ForbiddenWordInput
import com.soofashion.mpts.module.aikucun.dto.ImageResult
import com.soofashion.mpts.module.aikucun.dto.PushOverrides
import com.soofashion.mpts.module.aikucun.entity.AikucunForbiddenWordEntity
import com.soofashion.mpts.module.product.entity.ProductEntity
import com.soofashion.mpts.module.product.service.ProductSkuService
import org.springframework.stereotype.Service

/**
 * 爱库存违禁词配置与发布前检查。
 *
 * 检查范围：商品名称、货号/款号、季节、材质、SKU 颜色/尺码、基本属性、色号覆盖值，
 * 以及每张将上传图片的文件名和归属货号。命中任意启用词即阻止发布。
 */
@Service
class AikucunForbiddenWordService(
    private val mapper: AikucunForbiddenWordMapper,
    private val productSkuService: ProductSkuService
) {

    fun page(keyword: String?, pageNum: Long, pageSize: Long): Page<AikucunForbiddenWordEntity> {
        val wrapper = QueryWrapper<AikucunForbiddenWordEntity>()
            .like(!keyword.isNullOrBlank(), "word", keyword?.trim())
            .orderByDesc("enabled")
            .orderByDesc("id")
        val size = pageSize.coerceIn(1, 200)
        return mapper.selectPage(Page(pageNum.coerceAtLeast(1), size), wrapper)
    }

    fun create(input: ForbiddenWordInput): Long {
        val word = normalizeWord(input.word)
        ensureNotExists(word, null)
        val entity = AikucunForbiddenWordEntity(
            word = word,
            category = input.category?.trim().orEmpty().take(32),
            remark = input.remark?.trim().orEmpty().take(255),
            enabled = input.enabled ?: true
        )
        mapper.insert(entity)
        return entity.id ?: error("违禁词新增失败")
    }

    fun update(id: Long, input: ForbiddenWordInput): Boolean {
        val exist = mapper.selectById(id) ?: throw IllegalArgumentException("违禁词不存在：$id")
        val word = input.word?.let { normalizeWord(it) } ?: exist.word
        ensureNotExists(word, id)
        val updated = exist.copy(
            word = word,
            category = input.category?.trim()?.take(32) ?: exist.category,
            remark = input.remark?.trim()?.take(255) ?: exist.remark,
            enabled = input.enabled ?: exist.enabled
        )
        return mapper.updateById(updated) > 0
    }

    fun delete(id: Long): Boolean {
        mapper.selectById(id) ?: throw IllegalArgumentException("违禁词不存在：$id")
        return mapper.deleteById(id) > 0
    }

    fun batchCreate(input: ForbiddenBatchInput): Int {
        val words = input.words
            .mapNotNull { it.trim().takeIf { w -> w.isNotEmpty() } }
            .distinct()
        if (words.isEmpty()) throw IllegalArgumentException("请填写至少一个违禁词")
        if (words.any { it.length > 64 }) throw IllegalArgumentException("单个违禁词不能超过64字")
        val existing = mapper.selectList(
            QueryWrapper<AikucunForbiddenWordEntity>().`in`("word", words)
        ).map { it.word }.toHashSet()
        val toInsert = words.filter { it !in existing }
        toInsert.forEach { word ->
            mapper.insert(
                AikucunForbiddenWordEntity(
                    word = word,
                    category = input.category?.trim().orEmpty().take(32),
                    remark = input.remark?.trim().orEmpty().take(255)
                )
            )
        }
        return toInsert.size
    }

    fun enabledWords(): List<String> =
        mapper.selectList(
            QueryWrapper<AikucunForbiddenWordEntity>()
                .eq("enabled", true)
                .orderByAsc("id")
        ).map { it.word }.filter { it.isNotBlank() }

    /**
     * 发布前检查：文本字段 + 图片上下文。
     * 不做 OCR，图片检查的是文件名与归属货号等已入库文本。
     */
    fun check(
        product: ProductEntity,
        overrides: PushOverrides?,
        images: List<ImageResult>
    ): ForbiddenCheckResult {
        val words = enabledWords()
        if (words.isEmpty()) {
            return ForbiddenCheckResult(
                passed = true,
                checkedWords = 0,
                imageHits = images.distinctBy { it.localUrl }
                    .map { ForbiddenImageHit(it.localUrl, it.sceneName, it.msn) }
            )
        }

        val fields = mutableListOf<Pair<String, String>>()
        fun addField(name: String, value: String?) {
            val v = value?.trim().orEmpty()
            if (v.isNotEmpty()) fields += name to v
        }

        addField("商品名称", product.name)
        addField("款号", product.osn)
        addField("货号", product.msn)
        addField("季节", product.seasons)
        addField("材质", overrides?.material)
        overrides?.colorMsn?.forEach { (color, code) ->
            addField("色号[$color]", code)
        }
        overrides?.basicProperties?.forEach { prop ->
            addField("基本属性[${prop.code}]", prop.value)
        }
        val skus = productSkuService.listByProduct(product.osn)
        skus.map { it.color }.filter { it.isNotBlank() }.distinct().forEach { addField("颜色", it) }
        skus.map { it.size }.filter { it.isNotBlank() }.distinct().forEach { addField("尺码", it) }

        val textHits = mutableListOf<ForbiddenTextHit>()
        fields.forEach { (field, value) ->
            words.forEach { word ->
                if (value.contains(word, ignoreCase = true)) {
                    if (textHits.none { it.word == word && it.field == field && it.value == value }) {
                        textHits += ForbiddenTextHit(word, field, value)
                    }
                }
            }
        }

        val imageHits = images.distinctBy { it.localUrl }.map { image ->
            val fileName = image.localUrl.replace('\\', '/').substringAfterLast('/')
            val values = buildList {
                if (fileName.isNotBlank()) add("图片文件名" to fileName)
                image.msn?.trim()?.takeIf { it.isNotEmpty() }?.let { add("图片归属货号" to it) }
            }
            val hitWords = mutableListOf<String>()
            values.forEach { (_, value) ->
                words.forEach { word ->
                    if (value.contains(word, ignoreCase = true) && word !in hitWords) {
                        hitWords += word
                    }
                }
            }
            ForbiddenImageHit(
                localUrl = image.localUrl,
                sceneName = image.sceneName,
                msn = image.msn,
                hits = hitWords
            )
        }

        return ForbiddenCheckResult(
            passed = textHits.isEmpty() && imageHits.all { it.hits.isEmpty() },
            checkedWords = words.size,
            textHits = textHits,
            imageHits = imageHits
        )
    }

    private fun normalizeWord(raw: String?): String {
        val word = raw?.trim().orEmpty()
        if (word.isEmpty()) throw IllegalArgumentException("违禁词不能为空")
        if (word.length > 64) throw IllegalArgumentException("违禁词不能超过64字")
        return word
    }

    private fun ensureNotExists(word: String, excludeId: Long?) {
        val exists = mapper.selectCount(
            QueryWrapper<AikucunForbiddenWordEntity>()
                .eq("word", word)
                .ne(excludeId != null, "id", excludeId)
        ) ?: 0L
        if (exists > 0) throw IllegalArgumentException("违禁词已存在：$word")
    }
}
