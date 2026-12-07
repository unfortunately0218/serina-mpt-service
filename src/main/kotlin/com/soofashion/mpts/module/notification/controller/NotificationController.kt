package com.soofashion.mpts.module.notification.controller

import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.notification.entity.SysNotificationEntity
import com.soofashion.mpts.module.notification.service.NotificationService
import com.soofashion.mpts.module.user.security.CustomUserDetails
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * 站内通知：当前登录用户查看自己的通知、标记已读。
 */
@RestController
@RequestMapping("/api/notifications")
class NotificationController(
    private val notificationService: NotificationService
) {

    @GetMapping("/unread-count")
    fun unreadCount(): ResponseResult<Long> {
        return try {
            ResponseResult.success(notificationService.unreadCount(currentUsername()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询未读通知失败")
        }
    }

    @GetMapping
    fun page(
        @RequestParam(defaultValue = "1") pageNum: Long,
        @RequestParam(defaultValue = "20") pageSize: Long
    ): ResponseResult<Page<SysNotificationEntity>> {
        return try {
            ResponseResult.success(
                notificationService.page(currentUsername(), pageNum, pageSize.coerceAtMost(50))
            )
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询通知失败")
        }
    }

    @PostMapping("/{id}/read")
    fun markRead(@PathVariable id: Long): ResponseResult<Boolean> {
        return try {
            ResponseResult.success(notificationService.markRead(id, currentUsername()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "标记已读失败")
        }
    }

    @PostMapping("/read-all")
    fun markAllRead(): ResponseResult<Int> {
        return try {
            ResponseResult.success(notificationService.markAllRead(currentUsername()))
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "全部已读失败")
        }
    }

    private fun currentUsername(): String {
        val auth = SecurityContextHolder.getContext().authentication ?: return "system"
        return (auth.principal as? CustomUserDetails)?.username ?: "system"
    }
}
