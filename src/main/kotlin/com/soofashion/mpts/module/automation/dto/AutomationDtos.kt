package com.soofashion.mpts.module.automation.dto

import java.time.LocalDateTime

data class AutomationScriptSaveRequest(
    var name: String = "",
    var description: String = "",
    var scriptType: String = "FLOW",
    var flowJson: String? = null,
    var jsCode: String? = null,
    var inputsJson: String? = null,
    var tags: String = "",
    var libraryId: Long? = null
)

data class AutomationScriptItem(
    var id: Long? = null,
    var name: String = "",
    var description: String = "",
    var scriptType: String = "FLOW",
    var owner: String = "",
    var visibility: String = "PRIVATE",
    var libraryId: Long? = null,
    var libraryName: String? = null,
    var tags: String = "",
    var inputsJson: String? = null,
    var createTime: LocalDateTime? = null,
    var updateTime: LocalDateTime? = null
)

data class AutomationScriptDetail(
    var id: Long? = null,
    var name: String = "",
    var description: String = "",
    var scriptType: String = "FLOW",
    var owner: String = "",
    var visibility: String = "PRIVATE",
    var libraryId: Long? = null,
    var flowJson: String? = null,
    var jsCode: String? = null,
    var inputsJson: String? = null,
    var tags: String = ""
)

data class AutomationShareRequest(
    var scriptId: Long = 0,
    var shareType: String = "SCRIPT",
    var scheduleId: Long? = null,
    var toUsers: List<String> = emptyList(),
    var message: String = ""
)

data class AutomationShareItem(
    var id: Long? = null,
    var shareType: String = "SCRIPT",
    var scriptId: Long = 0,
    var scriptName: String = "",
    var fromUser: String = "",
    var toUser: String = "",
    var message: String = "",
    var scheduleJson: String? = null,
    var status: String = "PENDING",
    var createTime: LocalDateTime? = null
)

data class AutomationScheduleSaveRequest(
    var name: String = "",
    var scriptId: Long = 0,
    var cron: String = "",
    var enabled: Int = 1,
    var paramsJson: String? = null
)

data class AutomationScheduleItem(
    var id: Long? = null,
    var name: String = "",
    var scriptId: Long = 0,
    var scriptName: String = "",
    var cron: String = "",
    var enabled: Int = 1,
    var paramsJson: String? = null,
    var lastRunAt: LocalDateTime? = null,
    var lastStatus: String? = null,
    var lastError: String? = null,
    var nextRunAt: LocalDateTime? = null,
    var createTime: LocalDateTime? = null
)

data class AutomationLibrarySaveRequest(
    var name: String = "",
    var description: String = ""
)

data class AutomationLibraryItem(
    var id: Long? = null,
    var name: String = "",
    var description: String = "",
    var owner: String = "",
    var scriptCount: Long = 0,
    var createTime: LocalDateTime? = null
)

data class AutomationRunRequest(
    var inputs: Map<String, Any?> = emptyMap()
)

data class AutomationDatasetField(
    var key: String = "",
    var label: String = ""
)

data class AutomationDatasetFilter(
    var key: String = "",
    var label: String = "",
    var type: String = "text",
    var ops: List<String> = listOf("eq"),
    var options: List<String> = emptyList(),
    var placeholder: String = ""
)

data class AutomationDatasetInfo(
    var key: String = "",
    var name: String = "",
    var description: String = "",
    var fields: List<AutomationDatasetField> = emptyList(),
    var filters: List<AutomationDatasetFilter> = emptyList()
)

/** 前端下发的单个筛选条件：mode = fixed | input | script */
data class AutomationFilterCondition(
    var field: String = "",
    var op: String = "eq",
    var mode: String = "fixed",
    var value: Any? = null,
    var inputKey: String? = null,
    var code: String? = null
)

/**
 * 筛选条件表达式树：叶子是单个条件，组合节点带 logic（AND/OR）。
 * 顶层组合由条件与条件组共同构成，条件组内部可再选 AND/OR。
 */
sealed interface AutomationFilterExpr

data class AutomationFilterLeaf(
    var condition: AutomationFilterCondition = AutomationFilterCondition()
) : AutomationFilterExpr

data class AutomationFilterGroup(
    var logic: String = "AND",
    var children: List<AutomationFilterExpr> = emptyList()
) : AutomationFilterExpr
