package com.soofashion.mpts.module.automation.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.soofashion.mpts.module.automation.dao.AutomationLibraryMapper
import com.soofashion.mpts.module.automation.dao.AutomationScriptMapper
import com.soofashion.mpts.module.automation.dto.AutomationLibraryItem
import com.soofashion.mpts.module.automation.dto.AutomationLibrarySaveRequest
import com.soofashion.mpts.module.automation.entity.AutomationScriptEntity
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

/** 公共脚本库：任何用户可创建，库与脚本全员可见，只有创建人可维护。 */
@Service
class AutomationLibraryService(
    private val libraryMapper: AutomationLibraryMapper,
    private val scriptMapper: AutomationScriptMapper
) {

    fun list(): List<AutomationLibraryItem> {
        val libraries = libraryMapper.selectList(
            QueryWrapper<com.soofashion.mpts.module.automation.entity.AutomationLibraryEntity>()
                .eq("is_public", 1)
                .orderByDesc("create_time")
        )
        val counts = scriptMapper.selectList(
            QueryWrapper<AutomationScriptEntity>()
                .select("library_id")
                .isNotNull("library_id")
        ).groupingBy { it.libraryId }.eachCount()
        return libraries.map {
            AutomationLibraryItem(
                id = it.id,
                name = it.name,
                description = it.description,
                owner = it.owner,
                scriptCount = (counts[it.id] ?: 0).toLong(),
                createTime = it.createTime
            )
        }
    }

    fun create(request: AutomationLibrarySaveRequest, user: String): Long {
        require(request.name.isNotBlank()) { "脚本库名称不能为空" }
        val entity = com.soofashion.mpts.module.automation.entity.AutomationLibraryEntity(
            name = request.name.trim(),
            description = request.description,
            owner = user,
            isPublic = 1,
            createTime = LocalDateTime.now(),
            updateTime = LocalDateTime.now()
        )
        libraryMapper.insert(entity)
        return entity.id!!
    }

    /** 删除公共库时，库内脚本退回各自归属人的私有库 */
    @Transactional
    fun delete(id: Long, user: String): Boolean {
        val library = libraryMapper.selectById(id) ?: return false
        require(library.owner == user) { "只能删除自己创建的公共脚本库" }
        scriptMapper.update(
            null,
            UpdateWrapper<AutomationScriptEntity>()
                .eq("library_id", id)
                .set("library_id", null)
                .set("visibility", "PRIVATE")
        )
        libraryMapper.deleteById(id)
        return true
    }
}
