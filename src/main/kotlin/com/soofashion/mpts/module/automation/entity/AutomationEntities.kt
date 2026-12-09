package com.soofashion.mpts.module.automation.entity

import com.baomidou.mybatisplus.annotation.IdType
import com.baomidou.mybatisplus.annotation.TableField
import com.baomidou.mybatisplus.annotation.TableId
import com.baomidou.mybatisplus.annotation.TableName
import java.io.Serializable
import java.time.LocalDateTime

/** 自动化脚本：FLOW-可视化流程 / JS-脚本代码；owner 决定个人脚本库隔离 */
@TableName("automation_script")
data class AutomationScriptEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,
    var name: String = "",
    var description: String = "",
    @TableField("script_type")
    var scriptType: String = "FLOW",
    var owner: String = "",
    var visibility: String = "PRIVATE",
    @TableField("library_id")
    var libraryId: Long? = null,
    @TableField("flow_json")
    var flowJson: String? = null,
    @TableField("js_code")
    var jsCode: String? = null,
    @TableField("inputs_json")
    var inputsJson: String? = null,
    var tags: String = "",
    @TableField("from_share_id")
    var fromShareId: Long? = null,
    @TableField("create_time")
    var createTime: LocalDateTime? = null,
    @TableField("update_time")
    var updateTime: LocalDateTime? = null
) : Serializable

@TableName("automation_library")
data class AutomationLibraryEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,
    var name: String = "",
    var description: String = "",
    var owner: String = "",
    @TableField("is_public")
    var isPublic: Int = 1,
    @TableField("create_time")
    var createTime: LocalDateTime? = null,
    @TableField("update_time")
    var updateTime: LocalDateTime? = null
) : Serializable

@TableName("automation_share")
data class AutomationShareEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,
    @TableField("share_type")
    var shareType: String = "SCRIPT",
    @TableField("script_id")
    var scriptId: Long = 0,
    @TableField("script_name")
    var scriptName: String = "",
    @TableField("from_user")
    var fromUser: String = "",
    @TableField("to_user")
    var toUser: String = "",
    var message: String = "",
    @TableField("schedule_json")
    var scheduleJson: String? = null,
    var status: String = "PENDING",
    @TableField("create_time")
    var createTime: LocalDateTime? = null,
    @TableField("handle_time")
    var handleTime: LocalDateTime? = null
) : Serializable

@TableName("automation_schedule")
data class AutomationScheduleEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,
    var name: String = "",
    @TableField("script_id")
    var scriptId: Long = 0,
    var owner: String = "",
    var cron: String = "",
    var enabled: Int = 1,
    @TableField("params_json")
    var paramsJson: String? = null,
    @TableField("last_run_at")
    var lastRunAt: LocalDateTime? = null,
    @TableField("last_status")
    var lastStatus: String? = null,
    @TableField("last_error")
    var lastError: String? = null,
    @TableField("create_time")
    var createTime: LocalDateTime? = null,
    @TableField("update_time")
    var updateTime: LocalDateTime? = null
) : Serializable

@TableName("automation_run_log")
data class AutomationRunLogEntity(
    @TableId(type = IdType.AUTO)
    var id: Long? = null,
    @TableField("script_id")
    var scriptId: Long = 0,
    @TableField("script_name")
    var scriptName: String = "",
    @TableField("schedule_id")
    var scheduleId: Long? = null,
    var owner: String = "",
    @TableField("trigger_type")
    var triggerType: String = "MANUAL",
    var status: String = "RUNNING",
    @TableField("input_json")
    var inputJson: String? = null,
    @TableField("output_json")
    var outputJson: String? = null,
    @TableField("error_message")
    var errorMessage: String? = null,
    @TableField("started_at")
    var startedAt: LocalDateTime? = null,
    @TableField("finished_at")
    var finishedAt: LocalDateTime? = null,
    @TableField("duration_ms")
    var durationMs: Long? = null
) : Serializable
