package com.soofashion.mpts.module.compass.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.compass.dao.CompassSkuSalesMapper
import com.soofashion.mpts.module.compass.dao.WarehousePrefixConfigMapper
import com.soofashion.mpts.module.compass.dto.WarehousePrefixGroupDto
import com.soofashion.mpts.module.compass.dto.WarehousePrefixGroupRequest
import com.soofashion.mpts.module.compass.entity.WarehousePrefixConfigEntity
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

@Service
class WarehousePrefixConfigService(
    private val mapper: WarehousePrefixConfigMapper,
    private val compassSkuSalesMapper: CompassSkuSalesMapper,
    private val summaryService: CompassSummaryService
) {

    companion object {
        private const val MAIN_WAREHOUSE = "主仓"
    }

    fun page(pageNum: Long, pageSize: Long, keyword: String?): Page<WarehousePrefixConfigEntity> {
        val wrapper = QueryWrapper<WarehousePrefixConfigEntity>()
        if (!keyword.isNullOrBlank()) {
            wrapper.and { w ->
                w.like("prefix", keyword)
                    .or().like("warehouse_name", keyword)
                    .or().like("remark", keyword)
            }
        }
        wrapper.orderByAsc("prefix")
        return mapper.selectPage(Page(pageNum, pageSize), wrapper)
    }

    fun listAll(): List<WarehousePrefixConfigEntity> {
        return mapper.selectList(
            QueryWrapper<WarehousePrefixConfigEntity>().orderByAsc("prefix")
        )
    }

    /** 仓库维度列表：一个仓库聚合多个前缀；主仓始终存在且排在最前。 */
    fun groups(keyword: String? = null): List<WarehousePrefixGroupDto> {
        val grouped = listAll()
            .filter { it.warehouseName.isNotBlank() }
            .groupBy { it.warehouseName.trim() }
            .toMutableMap()
        if (MAIN_WAREHOUSE !in grouped) grouped[MAIN_WAREHOUSE] = emptyList()
        val key = keyword?.trim()?.lowercase().orEmpty()
        return grouped.map { (name, rows) ->
            WarehousePrefixGroupDto(
                warehouseName = name,
                prefixes = rows.map { it.prefix.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .sorted(),
                remark = rows.map { it.remark.trim() }.firstOrNull { it.isNotEmpty() } ?: "",
                builtin = name == MAIN_WAREHOUSE,
                updateTime = rows.maxOfOrNull { it.updateTime ?: LocalDateTime.MIN }
                    ?.takeIf { it != LocalDateTime.MIN }
            )
        }.filter { group ->
            key.isEmpty() ||
                group.warehouseName.lowercase().contains(key) ||
                group.remark.lowercase().contains(key) ||
                group.prefixes.any { it.lowercase().contains(key) }
        }.sortedWith(compareBy({ !it.builtin }, { it.warehouseName }))
    }

    /**
     * 新增 / 更新仓库及其绑定前缀。
     * 主仓名称不可修改；前缀全局唯一；同一仓库可绑定多个前缀。
     */
    @Transactional
    fun saveGroup(request: WarehousePrefixGroupRequest): Boolean {
        val originalName = request.originalName?.trim()?.takeIf { it.isNotEmpty() }
        val name = request.warehouseName.trim()
        val prefixes = request.prefixes.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val remark = request.remark.trim()
        require(name.isNotEmpty()) { "仓库名称不能为空" }
        require(prefixes.isNotEmpty()) { "请至少绑定一个款号前缀" }
        if (originalName == null) {
            require(name != MAIN_WAREHOUSE) { "主仓为内置仓库，不支持新增" }
            require(existsWarehouse(name).not()) { "仓库[$name]已存在" }
        } else {
            require(originalName != MAIN_WAREHOUSE || name == MAIN_WAREHOUSE) { "主仓名称不可修改" }
            if (name != originalName) {
                require(existsWarehouse(name).not()) { "仓库[$name]已存在" }
            }
        }
        val excludeName = originalName ?: name
        prefixes.forEach { prefix ->
            val conflict = mapper.selectOne(
                QueryWrapper<WarehousePrefixConfigEntity>()
                    .eq("prefix", prefix)
                    .ne("warehouse_name", excludeName)
                    .last("LIMIT 1")
            )
            require(conflict == null) {
                "前缀[$prefix]已绑定到仓库[${conflict?.warehouseName}]"
            }
        }

        val existing = if (originalName != null) {
            mapper.selectList(
                QueryWrapper<WarehousePrefixConfigEntity>().eq("warehouse_name", originalName)
            )
        } else {
            emptyList()
        }
        val now = LocalDateTime.now()
        existing.forEach { row ->
            if (row.prefix in prefixes) {
                row.warehouseName = name
                row.remark = remark
                row.updateTime = now
                mapper.updateById(row)
            } else {
                row.id?.let { mapper.deleteById(it) }
            }
        }
        val existingPrefixes = existing.map { it.prefix }.toSet()
        prefixes.filter { it !in existingPrefixes }.forEach { prefix ->
            mapper.insert(
                WarehousePrefixConfigEntity(
                    prefix = prefix,
                    warehouseName = name,
                    remark = remark,
                    createTime = now,
                    updateTime = now
                )
            )
        }
        summaryService.rebuildAsync()
        return true
    }

    /** 删除仓库及其全部前缀；主仓为内置仓库不可删除。 */
    @Transactional
    fun deleteGroup(warehouseName: String): Boolean {
        val name = warehouseName.trim()
        require(name != MAIN_WAREHOUSE) { "主仓为内置仓库，不支持删除" }
        val deleted = mapper.delete(
            QueryWrapper<WarehousePrefixConfigEntity>().eq("warehouse_name", name)
        ) > 0
        if (deleted) summaryService.rebuildAsync()
        return deleted
    }

    private fun existsWarehouse(name: String): Boolean =
        mapper.selectCount(
            QueryWrapper<WarehousePrefixConfigEntity>().eq("warehouse_name", name)
        ) > 0

    fun add(entity: WarehousePrefixConfigEntity): Long {
        checkPrefixUnique(entity.prefix, null)
        entity.createTime = LocalDateTime.now()
        entity.updateTime = LocalDateTime.now()
        mapper.insert(entity)
        summaryService.rebuildAsync()
        return entity.id ?: throw IllegalStateException("ID生成失败")
    }

    fun update(entity: WarehousePrefixConfigEntity): Boolean {
        if (entity.id == null) throw IllegalArgumentException("缺少ID")
        checkPrefixUnique(entity.prefix, entity.id)
        entity.updateTime = LocalDateTime.now()
        val updated = mapper.updateById(entity) > 0
        if (updated) summaryService.rebuildAsync()
        return updated
    }

    fun delete(id: Long): Boolean {
        val deleted = mapper.deleteById(id) > 0
        if (deleted) summaryService.rebuildAsync()
        return deleted
    }

    fun resolveWarehouse(msn: String): String? {
        if (msn.isBlank()) return null
        val all = listAll()
        val matched = all.filter { msn.startsWith(it.prefix) }
            .maxByOrNull { it.prefix.length }
        return matched?.warehouseName
    }

    /**
     * 从罗盘销售数据中提取所有款号前缀（去重）
     * 默认取前1位作为前缀
     */
    fun listAvailablePrefixes(prefixLength: Int = 1): List<String> {
        val wrapper = QueryWrapper<com.soofashion.mpts.module.compass.entity.CompassSkuSalesEntity>()
            .select("DISTINCT msn")
            .isNotNull("msn")
            .ne("msn", "")
        val allMsns = compassSkuSalesMapper.selectList(wrapper).map { it.msn }.distinct()
        
        return allMsns
            .filter { it.length >= prefixLength }
            .map { it.substring(0, prefixLength) }
            .distinct()
            .sorted()
    }

    private fun checkPrefixUnique(prefix: String, excludeId: Long?) {
        if (prefix.isBlank()) throw IllegalArgumentException("款号前缀不能为空")
        val wrapper = QueryWrapper<WarehousePrefixConfigEntity>()
            .eq("prefix", prefix.trim())
            .ne(excludeId != null, "id", excludeId)
        if (mapper.selectCount(wrapper) > 0) {
            throw IllegalArgumentException("前缀[$prefix]已存在")
        }
    }
}
