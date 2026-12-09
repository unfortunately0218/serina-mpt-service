package com.soofashion.mpts.module.automation.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.soofashion.mpts.module.automation.dao.AutomationLibraryMapper
import com.soofashion.mpts.module.automation.dao.AutomationScriptMapper
import com.soofashion.mpts.module.automation.dto.AutomationScriptDetail
import com.soofashion.mpts.module.automation.dto.AutomationScriptItem
import com.soofashion.mpts.module.automation.dto.AutomationScriptSaveRequest
import com.soofashion.mpts.module.automation.entity.AutomationScriptEntity
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

/**
 * 个人脚本库：owner 隔离；挂在公共脚本库下的脚本全员可见。
 */
@Service
class AutomationScriptService(
    private val scriptMapper: AutomationScriptMapper,
    private val libraryMapper: AutomationLibraryMapper,
    private val runService: AutomationRunService
) {

    fun listMine(owner: String): List<AutomationScriptItem> {
        val list = scriptMapper.selectList(
            QueryWrapper<AutomationScriptEntity>()
                .select(
                    "id", "name", "description", "script_type", "owner", "visibility",
                    "library_id", "tags", "inputs_json", "create_time", "update_time"
                )
                .eq("owner", owner)
                .orderByDesc("update_time")
        )
        return withLibraryNames(list)
    }

    fun listPublic(keyword: String?, libraryId: Long?): List<AutomationScriptItem> {
        val wrapper = QueryWrapper<AutomationScriptEntity>()
            .select(
                "id", "name", "description", "script_type", "owner", "visibility",
                "library_id", "tags", "inputs_json", "create_time", "update_time"
            )
            .eq("visibility", "PUBLIC")
            .orderByDesc("update_time")
        if (libraryId != null) wrapper.eq("library_id", libraryId)
        if (!keyword.isNullOrBlank()) wrapper.like("name", keyword)
        return withLibraryNames(scriptMapper.selectList(wrapper))
    }

    fun detail(id: Long, user: String): AutomationScriptDetail {
        val entity = scriptMapper.selectById(id)
            ?: throw IllegalArgumentException("脚本不存在")
        require(entity.owner == user || entity.visibility == "PUBLIC") { "无权查看该脚本" }
        return AutomationScriptDetail(
            id = entity.id,
            name = entity.name,
            description = entity.description,
            scriptType = entity.scriptType,
            owner = entity.owner,
            visibility = entity.visibility,
            libraryId = entity.libraryId,
            flowJson = entity.flowJson,
            jsCode = entity.jsCode,
            inputsJson = entity.inputsJson,
            tags = entity.tags
        )
    }

    @Transactional
    fun create(request: AutomationScriptSaveRequest, user: String): Long {
        require(request.name.isNotBlank()) { "脚本名称不能为空" }
        val visibility = resolveVisibility(request.libraryId, user)
        val entity = AutomationScriptEntity(
            name = request.name.trim(),
            description = request.description,
            scriptType = if (request.scriptType == "JS") "JS" else "FLOW",
            owner = user,
            visibility = visibility,
            libraryId = request.libraryId,
            flowJson = request.flowJson,
            jsCode = request.jsCode,
            inputsJson = request.inputsJson,
            tags = request.tags,
            createTime = LocalDateTime.now(),
            updateTime = LocalDateTime.now()
        )
        scriptMapper.insert(entity)
        return entity.id!!
    }

    @Transactional
    fun update(id: Long, request: AutomationScriptSaveRequest, user: String): Boolean {
        val entity = scriptMapper.selectById(id) ?: throw IllegalArgumentException("脚本不存在")
        require(entity.owner == user) { "只能修改自己的脚本" }
        require(request.name.isNotBlank()) { "脚本名称不能为空" }
        val visibility = resolveVisibility(request.libraryId, user)
        return scriptMapper.updateById(
            entity.copy(
                name = request.name.trim(),
                description = request.description,
                scriptType = if (request.scriptType == "JS") "JS" else "FLOW",
                visibility = visibility,
                libraryId = request.libraryId,
                flowJson = request.flowJson,
                jsCode = request.jsCode,
                inputsJson = request.inputsJson,
                tags = request.tags,
                updateTime = LocalDateTime.now()
            )
        ) > 0
    }

    @Transactional
    fun delete(id: Long, user: String): Boolean {
        val entity = scriptMapper.selectById(id) ?: return false
        require(entity.owner == user) { "只能删除自己的脚本" }
        scriptMapper.deleteById(id)
        return true
    }

    /** 公共脚本 / 他人分享的脚本复制到自己的私有库 */
    @Transactional
    fun copyToMine(id: Long, user: String): Long {
        val source = scriptMapper.selectById(id) ?: throw IllegalArgumentException("脚本不存在")
        require(source.visibility == "PUBLIC" || source.owner == user) { "该脚本不可复制" }
        val copy = source.copy(
            id = null,
            owner = user,
            visibility = "PRIVATE",
            libraryId = null,
            fromShareId = source.id,
            name = if (source.owner == user) "${source.name}（副本）" else source.name,
            createTime = LocalDateTime.now(),
            updateTime = LocalDateTime.now()
        )
        scriptMapper.insert(copy)
        return copy.id!!
    }

    fun run(id: Long, user: String, inputs: Map<String, Any?>): Long {
        val script = scriptMapper.selectById(id) ?: throw IllegalArgumentException("脚本不存在")
        require(script.owner == user || script.visibility == "PUBLIC") { "无权执行该脚本" }
        return runService.trigger(script, "MANUAL", inputs, null, executedBy = user)
    }

    fun listOwnedSimple(user: String): List<Map<String, Any?>> =
        scriptMapper.selectList(
            QueryWrapper<AutomationScriptEntity>()
                .select("id", "name", "script_type", "inputs_json")
                .eq("owner", user)
                .orderByDesc("update_time")
        ).map {
            mapOf(
                "id" to it.id,
                "name" to it.name,
                "scriptType" to it.scriptType,
                "inputsJson" to it.inputsJson
            )
        }

    private fun resolveVisibility(libraryId: Long?, user: String): String {
        if (libraryId == null) return "PRIVATE"
        val library = libraryMapper.selectById(libraryId)
            ?: throw IllegalArgumentException("公共脚本库不存在")
        require(library.owner == user) { "只能把脚本放进自己创建的公共脚本库" }
        return if (library.isPublic == 1) "PUBLIC" else "PRIVATE"
    }

    private fun withLibraryNames(list: List<AutomationScriptEntity>): List<AutomationScriptItem> {
        if (list.isEmpty()) return emptyList()
        val libraryIds = list.mapNotNull { it.libraryId }.distinct()
        val libraries = if (libraryIds.isEmpty()) emptyMap()
        else libraryMapper.selectBatchIds(libraryIds).associate { it.id!! to it.name }
        return list.map {
            AutomationScriptItem(
                id = it.id,
                name = it.name,
                description = it.description,
                scriptType = it.scriptType,
                owner = it.owner,
                visibility = it.visibility,
                libraryId = it.libraryId,
                libraryName = it.libraryId?.let { id -> libraries[id] },
                tags = it.tags,
                inputsJson = it.inputsJson,
                createTime = it.createTime,
                updateTime = it.updateTime
            )
        }
    }
}
