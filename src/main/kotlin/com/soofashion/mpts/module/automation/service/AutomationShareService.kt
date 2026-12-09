package com.soofashion.mpts.module.automation.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.fasterxml.jackson.databind.ObjectMapper
import com.soofashion.mpts.module.automation.dao.AutomationScheduleMapper
import com.soofashion.mpts.module.automation.dao.AutomationScriptMapper
import com.soofashion.mpts.module.automation.dao.AutomationShareMapper
import com.soofashion.mpts.module.automation.dto.AutomationShareItem
import com.soofashion.mpts.module.automation.dto.AutomationShareRequest
import com.soofashion.mpts.module.automation.entity.AutomationScheduleEntity
import com.soofashion.mpts.module.automation.entity.AutomationScriptEntity
import com.soofashion.mpts.module.automation.entity.AutomationShareEntity
import com.soofashion.mpts.module.notification.service.NotificationService
import com.soofashion.mpts.module.user.dao.SysUserMapper
import com.soofashion.mpts.module.user.entity.SysUserEntity
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

/**
 * 脚本/定时任务分享：接收人在通知栏收到提醒，确认后复制到自己的脚本库。
 * 定时任务分享会连同 cron 与运行参数一起复制，接收后默认停用，需本人确认启用。
 */
@Service
class AutomationShareService(
    private val shareMapper: AutomationShareMapper,
    private val scriptMapper: AutomationScriptMapper,
    private val scheduleMapper: AutomationScheduleMapper,
    private val notificationService: NotificationService,
    private val objectMapper: ObjectMapper,
    private val sysUserMapper: SysUserMapper
) {
    private val bizType = "automation_share"

    /** 可分享对象：启用中的其他用户，支持用户名/昵称模糊搜索 */
    fun searchUsers(keyword: String?, self: String): List<Map<String, Any?>> {
        val wrapper = QueryWrapper<SysUserEntity>()
            .eq("enabled", 1)
            .ne("username", self)
            .orderByAsc("id")
            .last("LIMIT 50")
        if (!keyword.isNullOrBlank()) {
            val kw = keyword.trim()
            wrapper.and {
                it.like("username", kw).or().like("nickname", kw)
            }
        }
        return sysUserMapper.selectList(wrapper).map {
            mapOf(
                "username" to it.username,
                "nickname" to it.nickname
            )
        }
    }

    @Transactional
    fun share(request: AutomationShareRequest, fromUser: String): Int {
        val targets = request.toUsers.map { it.trim() }.filter { it.isNotEmpty() && it != fromUser }.distinct()
        require(targets.isNotEmpty()) { "请选择接收人" }
        val shareType = if (request.shareType == "SCHEDULE") "SCHEDULE" else "SCRIPT"

        val script: AutomationScriptEntity
        var scheduleJson: String? = null
        if (shareType == "SCHEDULE") {
            val scheduleId = request.scheduleId ?: throw IllegalArgumentException("缺少定时任务ID")
            val schedule = scheduleMapper.selectById(scheduleId)
                ?: throw IllegalArgumentException("定时任务不存在")
            require(schedule.owner == fromUser) { "只能分享自己的定时任务" }
            script = scriptMapper.selectById(schedule.scriptId)
                ?: throw IllegalArgumentException("任务关联的脚本不存在")
            scheduleJson = objectMapper.writeValueAsString(
                mapOf(
                    "name" to schedule.name,
                    "cron" to schedule.cron,
                    "paramsJson" to schedule.paramsJson
                )
            )
        } else {
            script = scriptMapper.selectById(request.scriptId)
                ?: throw IllegalArgumentException("脚本不存在")
            require(script.owner == fromUser) { "只能分享自己的脚本" }
        }

        targets.forEach { toUser ->
            val share = AutomationShareEntity(
                shareType = shareType,
                scriptId = script.id!!,
                scriptName = script.name,
                fromUser = fromUser,
                toUser = toUser,
                message = request.message,
                scheduleJson = scheduleJson,
                status = "PENDING",
                createTime = LocalDateTime.now()
            )
            shareMapper.insert(share)
            notificationService.push(
                listOf(toUser),
                "收到自动化${if (shareType == "SCHEDULE") "定时任务" else "脚本"}分享",
                "$fromUser 分享了【${script.name}】${if (request.message.isNotBlank()) "：${request.message}" else ""}，确认后自动加入你的脚本库",
                if (shareType == "SCHEDULE") "/automation/schedule?share=1" else "/automation/script?share=1",
                bizType,
                share.id
            )
        }
        return targets.size
    }

    fun shareType(shareId: Long, user: String): String {
        val share = shareMapper.selectById(shareId) ?: throw IllegalArgumentException("分享记录不存在")
        require(share.toUser == user) { "无权处理该分享" }
        return share.shareType
    }

    fun inbox(user: String): List<AutomationShareItem> =
        shareMapper.selectList(
            QueryWrapper<AutomationShareEntity>()
                .eq("to_user", user)
                .eq("status", "PENDING")
                .orderByDesc("id")
        ).map {
            AutomationShareItem(
                id = it.id,
                shareType = it.shareType,
                scriptId = it.scriptId,
                scriptName = it.scriptName,
                fromUser = it.fromUser,
                toUser = it.toUser,
                message = it.message,
                scheduleJson = it.scheduleJson,
                status = it.status,
                createTime = it.createTime
            )
        }

    @Transactional
    fun accept(shareId: Long, user: String): Long {
        val share = shareMapper.selectById(shareId) ?: throw IllegalArgumentException("分享记录不存在")
        require(share.toUser == user) { "无权处理该分享" }
        require(share.status == "PENDING") { "该分享已处理" }
        val source = scriptMapper.selectById(share.scriptId)
            ?: throw IllegalArgumentException("脚本已被删除，无法接收")

        val copy = source.copy(
            id = null,
            owner = user,
            visibility = "PRIVATE",
            libraryId = null,
            fromShareId = share.id,
            createTime = LocalDateTime.now(),
            updateTime = LocalDateTime.now()
        )
        scriptMapper.insert(copy)

        if (share.shareType == "SCHEDULE" && !share.scheduleJson.isNullOrBlank()) {
            val snapshot = runCatching { objectMapper.readTree(share.scheduleJson) }.getOrNull()
            if (snapshot != null) {
                val cron = snapshot.path("cron").asText()
                if (cron.isNotBlank()) {
                    scheduleMapper.insert(
                        AutomationScheduleEntity(
                            name = snapshot.path("name").asText().ifBlank { "${copy.name} 定时任务" },
                            scriptId = copy.id!!,
                            owner = user,
                            cron = cron,
                            enabled = 0,
                            paramsJson = snapshot.path("paramsJson").asText(null),
                            createTime = LocalDateTime.now(),
                            updateTime = LocalDateTime.now()
                        )
                    )
                }
            }
        }

        shareMapper.update(
            null,
            UpdateWrapper<AutomationShareEntity>().eq("id", shareId)
                .set("status", "ACCEPTED")
                .set("handle_time", LocalDateTime.now())
        )
        notificationService.removeByBiz(bizType, shareId)
        return copy.id!!
    }

    @Transactional
    fun reject(shareId: Long, user: String): Boolean {
        val share = shareMapper.selectById(shareId) ?: return false
        require(share.toUser == user) { "无权处理该分享" }
        shareMapper.update(
            null,
            UpdateWrapper<AutomationShareEntity>().eq("id", shareId)
                .set("status", "REJECTED")
                .set("handle_time", LocalDateTime.now())
        )
        notificationService.removeByBiz(bizType, shareId)
        return true
    }
}
