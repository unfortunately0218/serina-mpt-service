package com.soofashion.mpts.module.product.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.soofashion.mpts.module.product.dao.ProductExportSchemeMapper
import com.soofashion.mpts.module.product.dto.ProductExportSchemeDTO
import com.soofashion.mpts.module.product.dto.ProductExportSchemeSaveDTO
import com.soofashion.mpts.module.product.entity.ProductExportSchemeEntity
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.LocalDateTime

/**
 * 导出方案：保存/读取用户勾选的导出维度
 *
 * 方案按「用户 + 导出类型」隔离，同一用户同一类型下名称唯一；每个类型至多一个默认方案。
 */
@Service
class ProductExportSchemeService(
    private val mapper: ProductExportSchemeMapper,
    private val objectMapper: ObjectMapper
) {

    fun list(operator: String, exportType: String): List<ProductExportSchemeDTO> {
        val type = normalizeType(exportType)
        return mapper.selectList(
            QueryWrapper<ProductExportSchemeEntity>()
                .eq("created_by", operator)
                .eq("export_type", type)
                .orderByDesc("is_default")
                .orderByDesc("update_time")
                .orderByDesc("id")
        ).map { it.toDTO() }
    }

    @Transactional
    fun create(request: ProductExportSchemeSaveDTO, operator: String): Long {
        val type = normalizeType(request.exportType)
        val name = requireName(request.name)
        val fields = requireFields(request.fields)
        val count = mapper.selectCount(
            QueryWrapper<ProductExportSchemeEntity>()
                .eq("created_by", operator)
                .eq("export_type", type)
        )
        require(count < MAX_SCHEMES) { "导出方案最多保存 $MAX_SCHEMES 个，请先删除不用的方案" }
        requireNoDuplicateName(operator, type, name, null)

        val entity = ProductExportSchemeEntity(
            name = name,
            exportType = type,
            fieldsJson = objectMapper.writeValueAsString(fields),
            isDefault = request.isDefault == true,
            createdBy = operator,
            createTime = LocalDateTime.now()
        )
        mapper.insert(entity)
        val id = entity.id!!
        if (entity.isDefault) clearOtherDefault(operator, type, id)
        return id
    }

    @Transactional
    fun update(id: Long, request: ProductExportSchemeSaveDTO, operator: String) {
        val existing = loadOwned(id, operator)
        val type = if (request.exportType.isNullOrBlank()) existing.exportType
        else normalizeType(request.exportType)
        val name = if (request.name == null) existing.name else requireName(request.name)
        val fields = if (request.fields == null) readFields(existing.fieldsJson)
        else requireFields(request.fields)
        requireNoDuplicateName(operator, type, name, id)

        val isDefault = request.isDefault ?: existing.isDefault
        mapper.update(
            null,
            UpdateWrapper<ProductExportSchemeEntity>().eq("id", id).apply {
                set("name", name)
                set("export_type", type)
                set("fields_json", objectMapper.writeValueAsString(fields))
                set("is_default", isDefault)
            }
        )
        if (isDefault) clearOtherDefault(operator, type, id)
    }

    @Transactional
    fun delete(id: Long, operator: String) {
        loadOwned(id, operator)
        mapper.deleteById(id)
    }

    private fun loadOwned(id: Long, operator: String): ProductExportSchemeEntity {
        val entity = mapper.selectById(id) ?: throw IllegalArgumentException("导出方案不存在")
        require(entity.createdBy == operator) { "只能操作自己的导出方案" }
        return entity
    }

    private fun clearOtherDefault(operator: String, exportType: String, keepId: Long) {
        mapper.update(
            null,
            UpdateWrapper<ProductExportSchemeEntity>()
                .eq("created_by", operator)
                .eq("export_type", exportType)
                .ne("id", keepId)
                .set("is_default", false)
        )
    }

    private fun requireNoDuplicateName(operator: String, type: String, name: String, excludeId: Long?) {
        val wrapper = QueryWrapper<ProductExportSchemeEntity>()
            .eq("created_by", operator)
            .eq("export_type", type)
            .eq("name", name)
        if (excludeId != null) wrapper.ne("id", excludeId)
        require(mapper.selectCount(wrapper) == 0L) { "已存在同名方案「$name」，请换个名称" }
    }

    private fun requireName(raw: String?): String {
        val name = raw?.trim().orEmpty()
        require(name.isNotEmpty()) { "方案名称不能为空" }
        require(name.length <= 30) { "方案名称最多 30 个字" }
        return name
    }

    /** 维度规范化：过滤未知 key、去重，并按固定声明顺序保存 */
    private fun requireFields(raw: List<String>?): List<String> {
        val valid = raw.orEmpty().map { it.trim() }.filter { OfferingFields.isValid(it) }
        require(valid.isNotEmpty()) { "请至少选择一个导出维度" }
        return OfferingFields.normalize(valid).map { it.key }
    }

    private fun normalizeType(raw: String?): String {
        val type = raw?.trim()?.uppercase().orEmpty()
        require(type == "OFFERING") { "不支持的导出类型：${raw ?: ""}" }
        return type
    }

    private fun readFields(json: String): List<String> = runCatching {
        objectMapper.readValue(json, Array<String>::class.java).toList()
    }.getOrDefault(emptyList())

    private fun ProductExportSchemeEntity.toDTO() = ProductExportSchemeDTO(
        id = id ?: 0,
        name = name,
        exportType = exportType,
        fields = readFields(fieldsJson).filter { OfferingFields.isValid(it) },
        isDefault = isDefault,
        createTime = createTime,
        updateTime = updateTime
    )

    companion object {
        private const val MAX_SCHEMES = 30
    }
}
