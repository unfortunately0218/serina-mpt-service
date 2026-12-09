package com.soofashion.mpts.module.automation.controller

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.automation.dao.AutomationRunLogMapper
import com.soofashion.mpts.module.automation.dto.AutomationDatasetInfo
import com.soofashion.mpts.module.automation.dto.AutomationLibraryItem
import com.soofashion.mpts.module.automation.dto.AutomationLibrarySaveRequest
import com.soofashion.mpts.module.automation.dto.AutomationRunRequest
import com.soofashion.mpts.module.automation.dto.AutomationScheduleItem
import com.soofashion.mpts.module.automation.dto.AutomationScheduleSaveRequest
import com.soofashion.mpts.module.automation.dto.AutomationScriptDetail
import com.soofashion.mpts.module.automation.dto.AutomationScriptItem
import com.soofashion.mpts.module.automation.dto.AutomationScriptSaveRequest
import com.soofashion.mpts.module.automation.dto.AutomationShareItem
import com.soofashion.mpts.module.automation.dto.AutomationShareRequest
import com.soofashion.mpts.module.automation.entity.AutomationRunLogEntity
import com.soofashion.mpts.module.automation.service.AutomationDatasetService
import com.soofashion.mpts.module.automation.service.AutomationLibraryService
import com.soofashion.mpts.module.automation.service.AutomationScheduleService
import com.soofashion.mpts.module.automation.service.AutomationScriptService
import com.soofashion.mpts.module.automation.service.AutomationShareService
import com.soofashion.mpts.module.user.security.CustomUserDetails
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDateTime

private fun currentUsername(): String =
    (SecurityContextHolder.getContext().authentication?.principal as? CustomUserDetails)?.username
        ?: "system"

private fun currentPermissions(): Set<String> =
    (SecurityContextHolder.getContext().authentication?.principal as? CustomUserDetails)
        ?.permissionCodes?.toSet()
        ?: emptySet()

@RestController
@RequestMapping("/api/automation/scripts")
class AutomationScriptController(
    private val scriptService: AutomationScriptService
) {

    @RequiresPermission("automation:script:view")
    @GetMapping
    fun list(): ResponseResult<List<AutomationScriptItem>> = try {
        ResponseResult.success(scriptService.listMine(currentUsername()))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "查询脚本失败")
    }

    @RequiresPermission("automation:script:view", "automation:schedule:view", "automation:log:view")
    @GetMapping("/own")
    fun listOwned(): ResponseResult<List<Map<String, Any?>>> = try {
        ResponseResult.success(scriptService.listOwnedSimple(currentUsername()))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "查询脚本失败")
    }

    @RequiresPermission("automation:public:view")
    @GetMapping("/public")
    fun listPublic(
        @RequestParam(required = false) keyword: String?,
        @RequestParam(required = false) libraryId: Long?
    ): ResponseResult<List<AutomationScriptItem>> = try {
        ResponseResult.success(scriptService.listPublic(keyword, libraryId))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "查询公共脚本失败")
    }

    @RequiresPermission("automation:script:view", "automation:public:view")
    @GetMapping("/{id}")
    fun detail(@PathVariable id: Long): ResponseResult<AutomationScriptDetail> = try {
        ResponseResult.success(scriptService.detail(id, currentUsername()))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "查询脚本失败")
    }

    @OperationLog(module = "自动化流程", action = "新建脚本")
    @RequiresPermission("automation:script:manage")
    @PostMapping
    fun create(@RequestBody request: AutomationScriptSaveRequest): ResponseResult<Long> = try {
        ResponseResult.success(scriptService.create(request, currentUsername()))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "保存脚本失败")
    }

    @OperationLog(module = "自动化流程", action = "修改脚本")
    @RequiresPermission("automation:script:manage")
    @PutMapping("/{id}")
    fun update(@PathVariable id: Long, @RequestBody request: AutomationScriptSaveRequest): ResponseResult<Boolean> =
        try {
            ResponseResult.success(scriptService.update(id, request, currentUsername()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "保存脚本失败")
        }

    @OperationLog(module = "自动化流程", action = "删除脚本")
    @RequiresPermission("automation:script:delete")
    @DeleteMapping("/{id}")
    fun delete(@PathVariable id: Long): ResponseResult<Boolean> = try {
        ResponseResult.success(scriptService.delete(id, currentUsername()))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "删除脚本失败")
    }

    @OperationLog(module = "自动化流程", action = "复制公共脚本")
    @RequiresPermission("automation:public:copy")
    @PostMapping("/{id}/copy")
    fun copy(@PathVariable id: Long): ResponseResult<Long> = try {
        ResponseResult.success(scriptService.copyToMine(id, currentUsername()))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "复制脚本失败")
    }

    @OperationLog(module = "自动化流程", action = "执行脚本")
    @RequiresPermission("automation:script:run")
    @PostMapping("/{id}/run")
    fun run(@PathVariable id: Long, @RequestBody(required = false) request: AutomationRunRequest?): ResponseResult<Long> =
        try {
            ResponseResult.success(scriptService.run(id, currentUsername(), request?.inputs ?: emptyMap()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "执行脚本失败")
        }
}

@RestController
@RequestMapping("/api/automation/libraries")
class AutomationLibraryController(
    private val libraryService: AutomationLibraryService
) {

    @RequiresPermission("automation:public:view", "automation:public:manage")
    @GetMapping
    fun list(): ResponseResult<List<AutomationLibraryItem>> = try {
        ResponseResult.success(libraryService.list())
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "查询公共脚本库失败")
    }

    @OperationLog(module = "自动化流程", action = "创建公共脚本库")
    @RequiresPermission("automation:public:manage")
    @PostMapping
    fun create(@RequestBody request: AutomationLibrarySaveRequest): ResponseResult<Long> = try {
        ResponseResult.success(libraryService.create(request, currentUsername()))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "创建公共脚本库失败")
    }

    @OperationLog(module = "自动化流程", action = "删除公共脚本库")
    @RequiresPermission("automation:public:manage")
    @DeleteMapping("/{id}")
    fun delete(@PathVariable id: Long): ResponseResult<Boolean> = try {
        ResponseResult.success(libraryService.delete(id, currentUsername()))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "删除公共脚本库失败")
    }
}

@RestController
@RequestMapping("/api/automation/shares")
class AutomationShareController(
    private val shareService: AutomationShareService
) {

    @RequiresPermission("automation:script:view", "automation:schedule:view")
    @GetMapping("/inbox")
    fun inbox(): ResponseResult<List<AutomationShareItem>> = try {
        ResponseResult.success(shareService.inbox(currentUsername()))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "查询收到的分享失败")
    }

    @RequiresPermission("automation:script:share", "automation:schedule:share", "automation:schedule:manage", "automation:script:manage")
    @GetMapping("/users")
    fun users(@RequestParam(required = false) keyword: String?): ResponseResult<List<Map<String, Any?>>> = try {
        ResponseResult.success(shareService.searchUsers(keyword, currentUsername()))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "查询用户失败")
    }

    @OperationLog(module = "自动化流程", action = "分享脚本/任务")
    @RequiresPermission("automation:script:share", "automation:schedule:share", "automation:schedule:manage")
    @PostMapping
    fun share(@RequestBody request: AutomationShareRequest): ResponseResult<Int> = try {
        val perms = currentPermissions()
        if (request.shareType == "SCHEDULE") {
            require(perms.contains("automation:schedule:share") || perms.contains("automation:schedule:manage")) {
                "无权限分享定时任务"
            }
        } else {
            require(perms.contains("automation:script:share")) { "无权限分享脚本" }
        }
        ResponseResult.success(shareService.share(request, currentUsername()))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "分享失败")
    }

    @OperationLog(module = "自动化流程", action = "接收分享")
    @RequiresPermission("automation:script:manage", "automation:schedule:manage")
    @PostMapping("/{id}/accept")
    fun accept(@PathVariable id: Long): ResponseResult<Long> = try {
        // 接收分享会向本人脚本库写入新脚本（定时任务分享还会创建任务），按分享类型校验对应管理权限
        val perms = currentPermissions()
        require(perms.contains("automation:script:manage")) { "无权限接收分享：需要管理脚本权限" }
        if (shareService.shareType(id, currentUsername()) == "SCHEDULE") {
            require(perms.contains("automation:schedule:manage")) { "无权限接收定时任务分享：需要管理定时任务权限" }
        }
        ResponseResult.success(shareService.accept(id, currentUsername()))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "接收分享失败")
    }

    @OperationLog(module = "自动化流程", action = "拒绝分享")
    @RequiresPermission("automation:script:view", "automation:schedule:view")
    @PostMapping("/{id}/reject")
    fun reject(@PathVariable id: Long): ResponseResult<Boolean> = try {
        ResponseResult.success(shareService.reject(id, currentUsername()))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "处理分享失败")
    }
}

@RestController
@RequestMapping("/api/automation/schedules")
class AutomationScheduleController(
    private val scheduleService: AutomationScheduleService
) {

    @RequiresPermission("automation:schedule:view")
    @GetMapping
    fun list(): ResponseResult<List<AutomationScheduleItem>> = try {
        ResponseResult.success(scheduleService.listMine(currentUsername()))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "查询定时任务失败")
    }

    @RequiresPermission("automation:schedule:view")
    @GetMapping("/cron/next")
    fun cronNext(@RequestParam cron: String): ResponseResult<List<LocalDateTime>> = try {
        ResponseResult.success(scheduleService.nextTimes(cron))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "cron 解析失败")
    }

    @OperationLog(module = "自动化流程", action = "新建定时任务")
    @RequiresPermission("automation:schedule:manage")
    @PostMapping
    fun create(@RequestBody request: AutomationScheduleSaveRequest): ResponseResult<Long> = try {
        ResponseResult.success(scheduleService.create(request, currentUsername()))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "保存定时任务失败")
    }

    @OperationLog(module = "自动化流程", action = "修改定时任务")
    @RequiresPermission("automation:schedule:manage")
    @PutMapping("/{id}")
    fun update(
        @PathVariable id: Long,
        @RequestBody request: AutomationScheduleSaveRequest
    ): ResponseResult<Boolean> = try {
        ResponseResult.success(scheduleService.update(id, request, currentUsername()))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "保存定时任务失败")
    }

    @OperationLog(module = "自动化流程", action = "删除定时任务")
    @RequiresPermission("automation:schedule:delete")
    @DeleteMapping("/{id}")
    fun delete(@PathVariable id: Long): ResponseResult<Boolean> = try {
        ResponseResult.success(scheduleService.delete(id, currentUsername()))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "删除定时任务失败")
    }

    @OperationLog(module = "自动化流程", action = "启停定时任务")
    @RequiresPermission("automation:schedule:toggle")
    @PostMapping("/{id}/toggle")
    fun toggle(@PathVariable id: Long, @RequestParam enabled: Boolean): ResponseResult<Boolean> = try {
        ResponseResult.success(scheduleService.toggle(id, enabled, currentUsername()))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "操作定时任务失败")
    }

    @OperationLog(module = "自动化流程", action = "立即执行定时任务")
    @RequiresPermission("automation:schedule:run")
    @PostMapping("/{id}/run")
    fun run(@PathVariable id: Long): ResponseResult<Long> = try {
        ResponseResult.success(scheduleService.runNow(id, currentUsername()))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "执行定时任务失败")
    }
}

@RestController
@RequestMapping("/api/automation/logs")
class AutomationLogController(
    private val runLogMapper: AutomationRunLogMapper
) {

    @RequiresPermission("automation:log:view", "automation:script:view")
    @GetMapping
    fun page(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long,
        @RequestParam(required = false) status: String?,
        @RequestParam(required = false) scriptId: Long?
    ): ResponseResult<Page<AutomationRunLogEntity>> = try {
        val wrapper = QueryWrapper<AutomationRunLogEntity>()
            .eq("owner", currentUsername())
            .orderByDesc("id")
        if (!status.isNullOrBlank()) wrapper.eq("status", status)
        if (scriptId != null) wrapper.eq("script_id", scriptId)
        ResponseResult.success(runLogMapper.selectPage(Page(pageNum, pageSize), wrapper))
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "查询运行记录失败")
    }

    @RequiresPermission("automation:log:view", "automation:script:view")
    @GetMapping("/{id}")
    fun detail(@PathVariable id: Long): ResponseResult<AutomationRunLogEntity> = try {
        val log = runLogMapper.selectById(id)
        require(log != null && log.owner == currentUsername()) { "运行记录不存在" }
        ResponseResult.success(log)
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "查询运行记录失败")
    }
}

@RestController
@RequestMapping("/api/automation/datasets")
class AutomationDatasetController(
    private val datasetService: AutomationDatasetService
) {

    @RequiresPermission("automation:script:view")
    @GetMapping
    fun list(): ResponseResult<List<AutomationDatasetInfo>> = try {
        ResponseResult.success(datasetService.listDatasets())
    } catch (e: Exception) {
        ResponseResult.error(e.message ?: "查询数据集失败")
    }
}
