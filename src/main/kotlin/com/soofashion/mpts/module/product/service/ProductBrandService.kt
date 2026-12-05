package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.soofashion.mpts.module.product.dao.ProductBrandMapper
import com.soofashion.mpts.module.product.dao.ProductMapper
import com.soofashion.mpts.module.product.dto.ProductBrandCreateDTO
import com.soofashion.mpts.module.product.dto.ProductBrandUpdateDTO
import com.soofashion.mpts.module.product.entity.ProductBrandEntity
import com.soofashion.mpts.module.product.entity.ProductEntity
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

/**
 * 品牌档案服务：品牌名称与品牌SN绑定，商品保存/导入时以品牌表为准
 */
@Service
class ProductBrandService(
    private val productBrandMapper: ProductBrandMapper,
    private val productMapper: ProductMapper
) {

    fun list(keyword: String? = null): List<ProductBrandEntity> {
        val wrapper = QueryWrapper<ProductBrandEntity>().orderByAsc("brand_sn")
        if (!keyword.isNullOrBlank()) {
            val k = keyword.trim()
            wrapper.and { it.like("brand_sn", k).or().like("brand_name", k) }
        }
        return productBrandMapper.selectList(wrapper)
    }

    /** 品牌SN -> 品牌名称 */
    fun snNameMap(): Map<String, String> =
        productBrandMapper.selectList(QueryWrapper<ProductBrandEntity>().orderByAsc("brand_sn"))
            .associate { it.brandSn to it.brandName }

    /** 按SN取品牌，未维护时直接报错（商品保存/导入使用） */
    fun requireBySn(brandSn: String?): ProductBrandEntity {
        val sn = brandSn?.trim().orEmpty()
        if (sn.isBlank()) throw IllegalArgumentException("品牌SN(brandSn)不能为空")
        return productBrandMapper.selectOne(
            QueryWrapper<ProductBrandEntity>().eq("brand_sn", sn)
        ) ?: throw IllegalArgumentException("品牌SN未在品牌管理中维护：$sn")
    }

    @Transactional
    fun create(request: ProductBrandCreateDTO): Long {
        val sn = request.brandSn.trim()
        val name = request.brandName.trim()
        if (sn.isBlank()) throw IllegalArgumentException("品牌SN不能为空")
        if (name.isBlank()) throw IllegalArgumentException("品牌名称不能为空")
        if (productBrandMapper.selectCount(
                QueryWrapper<ProductBrandEntity>().eq("brand_sn", sn)
            ) > 0
        ) {
            throw IllegalArgumentException("品牌SN已存在：$sn")
        }
        val now = LocalDateTime.now()
        val entity = ProductBrandEntity(
            brandSn = sn,
            brandName = name,
            remark = request.remark.trim(),
            createTime = now,
            updateTime = now
        )
        productBrandMapper.insert(entity)
        return entity.id ?: throw IllegalStateException("品牌ID生成失败")
    }

    @Transactional
    fun update(id: Long, request: ProductBrandUpdateDTO): Boolean {
        val exist = productBrandMapper.selectById(id)
            ?: throw IllegalArgumentException("品牌不存在：$id")
        val name = request.brandName?.trim()
        if (name != null && name.isBlank()) throw IllegalArgumentException("品牌名称不能为空")
        if (name != null && name != exist.brandName) {
            // 商品上的品牌名是冗余字段，品牌改名后同步，列表/导出保持一致
            productMapper.update(
                null,
                UpdateWrapper<ProductEntity>()
                    .eq("brand_sn", exist.brandSn)
                    .set("brand_name", name)
            )
        }
        val patch = exist.copy(
            brandName = name ?: exist.brandName,
            remark = request.remark?.trim() ?: exist.remark,
            updateTime = LocalDateTime.now()
        )
        return productBrandMapper.updateById(patch) > 0
    }

    @Transactional
    fun delete(id: Long): Boolean {
        val exist = productBrandMapper.selectById(id)
            ?: throw IllegalArgumentException("品牌不存在：$id")
        val used = productMapper.selectCount(
            QueryWrapper<ProductEntity>().eq("brand_sn", exist.brandSn)
        )
        if (used > 0) {
            throw IllegalArgumentException("品牌 ${exist.brandSn} 已被 $used 个商品使用，不能删除")
        }
        return productBrandMapper.deleteById(id) > 0
    }
}
