package com.soofashion.mpts.common.aspect

import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.exception.PermissionDeniedException
import com.soofashion.mpts.module.user.security.CustomUserDetails
import org.aspectj.lang.ProceedingJoinPoint
import org.aspectj.lang.annotation.Around
import org.aspectj.lang.annotation.Aspect
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component

@Aspect
@Component
class PermissionAspect {

    @Around("@annotation(requiresPermission)")
    fun checkPermission(joinPoint: ProceedingJoinPoint, requiresPermission: RequiresPermission): Any? {
        val userDetails = currentUser()
            ?: throw PermissionDeniedException("请先登录")

        val requiredCodes = requiresPermission.value
        if (requiredCodes.isEmpty()) return joinPoint.proceed()

        val userPerms = userDetails.permissionCodes
        val hasPermission = requiredCodes.any { code ->
            userPerms.contains(code)
        }

        if (!hasPermission) {
            throw PermissionDeniedException("无权限访问：需要 ${requiredCodes.joinToString()}")
        }

        return joinPoint.proceed()
    }

    private fun currentUser(): CustomUserDetails? {
        val auth = SecurityContextHolder.getContext().authentication ?: return null
        return auth.principal as? CustomUserDetails
    }
}
