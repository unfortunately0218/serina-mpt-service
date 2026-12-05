package com.soofashion.mpts.module.user.security

import com.soofashion.mpts.module.user.dao.SysUserMapper
import com.soofashion.mpts.module.user.service.SysUserService
import org.springframework.security.core.userdetails.UserDetails
import org.springframework.security.core.userdetails.UserDetailsService
import org.springframework.security.core.userdetails.UsernameNotFoundException
import org.springframework.stereotype.Service

@Service
class CustomUserDetailsService(
    private val sysUserService: SysUserService,
    private val sysUserMapper: SysUserMapper
) : UserDetailsService {
    override fun loadUserByUsername(username: String): UserDetails {
        val user = sysUserService.getByUsername(username)
            ?: throw UsernameNotFoundException("用户不存在：$username")
        val userId = user.id ?: 0
        val roles = sysUserService.getUserRoles(userId)
        val permissions = sysUserMapper.selectPermissionCodesByUserId(userId)
        return CustomUserDetails(user, roles, permissions)
    }
}
