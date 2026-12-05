package com.soofashion.mpts.module.compass.dto

import com.soofashion.mpts.module.compass.entity.VipActivityPlanEntity
import java.io.Serializable

/** 活动计划导入结果 */
data class VipActivityPlanImportResult(
    val success: Boolean,
    val message: String,
    val totalRows: Int = 0,
    val inserted: Int = 0,
    val updated: Int = 0,
    val errors: List<String> = emptyList()
) : Serializable

/** 主计划 / 子计划候选（批量筛选与新建时选择已有主计划） */
data class VipActivityPlanOptionItem(
    val id: String = "",
    val name: String = ""
) : Serializable

/** 活动类型 / 活动等级 / 主计划 / 子计划候选值 */
data class VipActivityPlanOptions(
    val activityTypes: List<String> = emptyList(),
    val priceLevels: List<String> = emptyList(),
    val mainPlans: List<VipActivityPlanOptionItem> = emptyList(),
    val subPlans: List<VipActivityPlanOptionItem> = emptyList()
) : Serializable

/** 甘特图数据：活动计划 + 下拉候选 */
data class VipActivityPlanGanttData(
    val plans: List<VipActivityPlanEntity> = emptyList(),
    val activityTypes: List<String> = emptyList(),
    val priceLevels: List<String> = emptyList(),
    val mainPlans: List<VipActivityPlanOptionItem> = emptyList(),
    val subPlans: List<VipActivityPlanOptionItem> = emptyList()
) : Serializable

/** 备注单独更新 */
data class VipActivityPlanRemarkRequest(
    val id: Long? = null,
    val remark: String = ""
) : Serializable

/** 甘特图导出文件：甘特图 sheet + 活动明细 sheet */
data class VipActivityPlanGanttExportFile(
    val fileName: String,
    val content: ByteArray
)

/** 导入模板文件 */
data class VipActivityPlanTemplateFile(
    val fileName: String,
    val content: ByteArray
)