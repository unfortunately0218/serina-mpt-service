package com.soofashion.mpts.module.aikucun.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.aikucun.dao.AikucunProductMapper
import com.soofashion.mpts.module.aikucun.entity.AikucunProductEntity
import org.springframework.stereotype.Service

/**
 * 爱库存上传状态（不落库）
 *
 * 以平台商品库 aikucun_product（aikucun.item.search 同步结果）为唯一依据：
 * 款号能在平台商品库中查到才算已上传。
 * 发布记录 SUCCESS 只代表 addProduct 接口受理，商品可能审核未通过、被平台删除，
 * 不能作为"已上传"的依据（如 X6304010 有成功发布记录但平台商品库中没有）。
 */
@Service
class AikucunUploadStatusService(
    private val productMapper: AikucunProductMapper
) {

    /**
     * 批量返回已上传到爱库存的款号（统一 trim + 大写，便于与本地款号比对）
     */
    fun uploadedOsns(osns: Collection<String>): Set<String> {
        val codes = osns.filter { it.isNotBlank() }.distinct()
        if (codes.isEmpty()) return emptySet()

        return productMapper.selectList(
            QueryWrapper<AikucunProductEntity>()
                .select("mer_style_no")
                .`in`("mer_style_no", codes)
        ).mapNotNullTo(mutableSetOf()) { it.merStyleNo?.trim()?.ifBlank { null }?.let(::normalize) }
    }

    fun normalize(osn: String): String = osn.trim().uppercase()
}
