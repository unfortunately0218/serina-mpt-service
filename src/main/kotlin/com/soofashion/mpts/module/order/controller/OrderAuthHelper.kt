package com.soofashion.mpts.module.order.controller

import com.soofashion.mpts.module.user.security.CustomUserDetails
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component

/**
 * 订单模块登录用户与角色辅助
 *
 * JWT 过滤器已把 principal 设为 CustomUserDetails（getUserId()），authorities 含 ROLE_ADMIN。
 */
@Component
class OrderAuthHelper {

    /** 当前登录用户 */
    fun currentUser(): CustomUserDetails {
        val principal = SecurityContextHolder.getContext().authentication?.principal
        if (principal is CustomUserDetails) return principal
        throw IllegalStateException("未登录")
    }
}
