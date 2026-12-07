package com.soofashion.mpts.module.notification.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.notification.dao.SysNotificationMapper
import com.soofashion.mpts.module.notification.entity.SysNotificationEntity
import org.springframework.stereotype.Service
import java.time.LocalDateTime

/**
 * 站内通知：只面向接收人本人查询与标记已读，已读记录不再计入未读角标。
 */
@Service
class NotificationService(
    private val notificationMapper: SysNotificationMapper
) {

    fun page(username: String, pageNum: Long, pageSize: Long): Page<SysNotificationEntity> {
        val wrapper = QueryWrapper<SysNotificationEntity>()
            .eq("username", username)
            .orderByDesc("id")
        return notificationMapper.selectPage(Page(pageNum, pageSize), wrapper)
    }

    fun unreadCount(username: String): Long =
        notificationMapper.selectCount(
            QueryWrapper<SysNotificationEntity>()
                .eq("username", username)
                .eq("read_flag", 0)
        )

    fun markRead(id: Long, username: String): Boolean {
        val now = LocalDateTime.now()
        val updated = notificationMapper.update(
            null,
            UpdateWrapper<SysNotificationEntity>()
                .eq("id", id)
                .eq("username", username)
                .eq("read_flag", 0)
                .set("read_flag", 1)
                .set("read_time", now)
        )
        return updated > 0
    }

    fun markAllRead(username: String): Int {
        val now = LocalDateTime.now()
        return notificationMapper.update(
            null,
            UpdateWrapper<SysNotificationEntity>()
                .eq("username", username)
                .eq("read_flag", 0)
                .set("read_flag", 1)
                .set("read_time", now)
        )
    }

    /** 批量推送：同一事件只给每个接收人建一条，调用方负责先清理失效提醒 */
    fun push(
        usernames: Collection<String>,
        title: String,
        content: String,
        link: String,
        bizType: String,
        bizId: Long?
    ) {
        val receivers = usernames.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (receivers.isEmpty()) return
        val now = LocalDateTime.now()
        receivers.forEach { username ->
            notificationMapper.insert(
                SysNotificationEntity(
                    username = username,
                    type = bizType.lowercase(),
                    title = title,
                    content = content,
                    link = link,
                    bizType = bizType,
                    bizId = bizId,
                    readFlag = 0,
                    createTime = now
                )
            )
        }
    }

    /** 计划撤回 / 删除后，待审批提醒随即失效，避免审批人继续收到过期通知 */
    fun removeByBiz(bizType: String, bizId: Long?) {
        if (bizId == null) return
        notificationMapper.delete(
            QueryWrapper<SysNotificationEntity>()
                .eq("biz_type", bizType)
                .eq("biz_id", bizId)
        )
    }
}
