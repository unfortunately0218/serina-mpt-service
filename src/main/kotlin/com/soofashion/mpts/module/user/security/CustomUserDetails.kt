package com.soofashion.mpts.module.user.security

import com.soofashion.mpts.module.user.entity.SysUserEntity
import org.springframework.security.core.GrantedAuthority
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.userdetails.UserDetails

class CustomUserDetails(
    private val user: SysUserEntity,
    private val roles: List<String>,
    val permissionCodes: List<String> = emptyList()
) : UserDetails {
    override fun getAuthorities(): Collection<GrantedAuthority> {
        val roleAuthorities = roles.map { SimpleGrantedAuthority(it) }
        val permAuthorities = permissionCodes.map { SimpleGrantedAuthority(it) }
        return roleAuthorities + permAuthorities
    }

    override fun getPassword(): String = user.password

    override fun getUsername(): String = user.username

    override fun isAccountNonExpired(): Boolean = true

    override fun isAccountNonLocked(): Boolean = true

    override fun isCredentialsNonExpired(): Boolean = true

    override fun isEnabled(): Boolean = user.enabled == 1

    fun getUserId(): Long = user.id ?: 0
}
