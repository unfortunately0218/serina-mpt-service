package com.soofashion.mpts.module.user.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.user.dao.SysRoleMapper
import com.soofashion.mpts.module.user.dao.SysUserMapper
import com.soofashion.mpts.module.user.dto.UserCreateDTO
import com.soofashion.mpts.module.user.dto.UserUpdateDTO
import com.soofashion.mpts.module.user.entity.SysRoleEntity
import com.soofashion.mpts.module.user.entity.SysUserEntity
import com.soofashion.mpts.module.user.vo.UserDetailVO
import com.soofashion.mpts.module.user.vo.UserListVO
import org.springframework.beans.factory.annotation.Value
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

@Service
class SysUserService(
    private val sysUserMapper: SysUserMapper,
    private val sysRoleMapper: SysRoleMapper,
    private val passwordEncoder: PasswordEncoder,
    private val roleHierarchyService: RoleHierarchyService
) {
    @Value($$"${system.user.account}")
    private lateinit var adminUsername: String

    @Value($$"${system.user.password}")
    private lateinit var adminPassword: String

    fun getByUsername(username: String): SysUserEntity? {
        return sysUserMapper.selectByUsername(username)
    }

    fun getUserRoles(userId: Long): List<String> {
        return sysUserMapper.selectRoleCodesByUserId(userId)
    }

    @Transactional
    fun register(username: String, rawPassword: String, nickname: String? = null): Boolean {
        if (sysUserMapper.selectByUsername(username) != null) {
            throw RuntimeException("用户名已存在")
        }
        val encodedPassword = passwordEncoder.encode(rawPassword)
        if (encodedPassword.isNullOrEmpty()) {
            throw RuntimeException("密码加密失败")
        }

        val user = SysUserEntity(
            username = username,
            password = encodedPassword,
            nickname = nickname
        )
        sysUserMapper.insert(user)

        // 默认给普通用户角色，管理员角色需要单独分配
        val userId = user.id ?: throw RuntimeException("用户ID生成失败")
        sysUserMapper.insertUserRole(userId, roleIdByCode("ROLE_USER"))
        return true
    }

    // 初始化管理员用户
    fun initAdminUser() {
        if (sysUserMapper.selectByUsername(adminUsername) == null) {
            val encodedPassword = passwordEncoder.encode(adminPassword)
            if (encodedPassword.isNullOrEmpty()) {
                throw RuntimeException("密码加密失败")
            }

            val admin = SysUserEntity(
                username = adminUsername,
                password = encodedPassword,
                nickname = "超级管理员"
            )
            sysUserMapper.insert(admin)
            val userId = admin.id ?: throw RuntimeException("管理员用户ID生成失败")
            sysUserMapper.insertUserRole(userId, roleIdByCode("ROLE_ADMIN"))
        }
    }

    /** 角色 ID 按 role_code 解析，避免空库自增顺序变化后硬编码 ID 错位 */
    private fun roleIdByCode(code: String): Long {
        return sysRoleMapper.selectOne(QueryWrapper<SysRoleEntity>().eq("role_code", code))?.id
            ?: throw IllegalStateException("角色不存在：$code")
    }

    // ====================== 用户管理 ======================

    /**
     * 用户分页（附带角色码列表）
     */
    fun page(
        pageNum: Long,
        pageSize: Long,
        username: String? = null,
        phone: String? = null,
        enabled: Int? = null
    ): Page<UserListVO> {
        val wrapper = QueryWrapper<SysUserEntity>()
            .like(!username.isNullOrBlank(), "username", username?.trim())
            .like(!phone.isNullOrBlank(), "phone", phone?.trim())
            .eq(enabled != null, "enabled", enabled)
            .orderByDesc("id")

        val page = Page<SysUserEntity>(pageNum, pageSize)
        val result = sysUserMapper.selectPage(page, wrapper)

        val vos = result.records.map { user ->
            val userId = user.id!!
            UserListVO(
                id = userId,
                username = user.username,
                nickname = user.nickname,
                phone = user.phone,
                email = user.email,
                enabled = user.enabled,
                createTime = user.createTime,
                roles = sysUserMapper.selectRoleCodesByUserId(userId),
                roleLevel = roleHierarchyService.userLevel(userId)
            )
        }
        val voPage = Page<UserListVO>(pageNum, pageSize, result.total)
        voPage.records = vos
        return voPage
    }

    /**
     * 用户详情（含 roleIds 与 roleCodes）
     */
    fun getDetail(id: Long): UserDetailVO? {
        val user = sysUserMapper.selectById(id) ?: return null
        return UserDetailVO(
            id = user.id!!,
            username = user.username,
            nickname = user.nickname,
            phone = user.phone,
            email = user.email,
            enabled = user.enabled,
            createTime = user.createTime,
            updateTime = user.updateTime,
            roleIds = sysUserMapper.selectRoleIdsByUserId(id),
            roleCodes = sysUserMapper.selectRoleCodesByUserId(id),
            roleLevel = roleHierarchyService.userLevel(id)
        )
    }

    /**
     * 创建用户（密码 BCrypt 加密，写 sys_user_role）
     */
    @Transactional
    fun create(request: UserCreateDTO): Long {
        if (request.username.isBlank()) throw IllegalArgumentException("用户名(username)不能为空")
        if (request.password.isBlank()) throw IllegalArgumentException("密码(password)不能为空")
        if (sysUserMapper.selectByUsername(request.username.trim()) != null) {
            throw IllegalArgumentException("用户名已存在：${request.username}")
        }
        validateAssignableRoles(request.roleIds)

        val encoded = passwordEncoder.encode(request.password)
        if (encoded.isNullOrEmpty()) throw RuntimeException("密码加密失败")

        val user = SysUserEntity(
            username = request.username.trim(),
            password = encoded,
            nickname = request.nickname?.trim(),
            phone = request.phone?.trim(),
            email = request.email?.trim(),
            enabled = request.enabled,
            createTime = LocalDateTime.now(),
            updateTime = LocalDateTime.now()
        )
        sysUserMapper.insert(user)
        val userId = user.id ?: throw IllegalStateException("用户ID生成失败")
        request.roleIds.forEach { roleId -> sysUserMapper.insertUserRole(userId, roleId) }
        return userId
    }

    /**
     * 更新用户基础信息（不改密码）
     */
    fun update(id: Long, request: UserUpdateDTO): Boolean {
        val exist = sysUserMapper.selectById(id) ?: throw IllegalArgumentException("用户不存在：$id")
        assertCanOperateUser(id)
        val patch = SysUserEntity(
            id = id,
            username = exist.username,
            password = exist.password,
            nickname = request.nickname ?: exist.nickname,
            phone = request.phone ?: exist.phone,
            email = request.email ?: exist.email,
            enabled = request.enabled ?: exist.enabled,
            updateTime = LocalDateTime.now()
        )
        return sysUserMapper.updateById(patch) > 0
    }

    /**
     * 重置密码（BCrypt 加密后更新）
     */
    fun resetPassword(id: Long, newPassword: String): Boolean {
        sysUserMapper.selectById(id) ?: throw IllegalArgumentException("用户不存在：$id")
        assertCanOperateUser(id)
        if (newPassword.isBlank()) throw IllegalArgumentException("新密码不能为空")
        val encoded = passwordEncoder.encode(newPassword)
        if (encoded.isNullOrEmpty()) throw RuntimeException("密码加密失败")
        return sysUserMapper.update(
            null,
            UpdateWrapper<SysUserEntity>()
                .set("password", encoded)
                .set("update_time", LocalDateTime.now())
                .eq("id", id)
        ) > 0
    }

    /**
     * 切换启用状态
     */
    fun updateStatus(id: Long, enabled: Int): Boolean {
        sysUserMapper.selectById(id) ?: throw IllegalArgumentException("用户不存在：$id")
        assertCanOperateUser(id)
        return sysUserMapper.update(
            null,
            UpdateWrapper<SysUserEntity>()
                .set("enabled", enabled)
                .set("update_time", LocalDateTime.now())
                .eq("id", id)
        ) > 0
    }

    /**
     * 全量替换用户角色（先删后增）
     */
    @Transactional
    fun updateRoles(id: Long, roleIds: List<Long>): Boolean {
        sysUserMapper.selectById(id) ?: throw IllegalArgumentException("用户不存在：$id")
        assertCanOperateUser(id)
        validateAssignableRoles(roleIds)
        sysUserMapper.deleteUserRolesByUserId(id)
        roleIds.forEach { roleId -> sysUserMapper.insertUserRole(id, roleId) }
        return true
    }

    /**
     * 删除用户及其角色关联
     */
    @Transactional
    fun delete(id: Long): Boolean {
        sysUserMapper.selectById(id) ?: throw IllegalArgumentException("用户不存在：$id")
        assertCanOperateUser(id)
        sysUserMapper.deleteUserRolesByUserId(id)
        return sysUserMapper.deleteById(id) > 0
    }

    // ====================== 私有工具 ======================

    /** 目标用户的有效等级必须低于当前登录用户 */
    private fun assertCanOperateUser(userId: Long) {
        roleHierarchyService.assertCanOperateLevel(roleHierarchyService.userLevel(userId))
    }

    /** 角色必须存在，且等级低于当前登录用户才可分配 */
    private fun validateAssignableRoles(roleIds: List<Long>) {
        roleIds.distinct().forEach { roleId ->
            val role = sysRoleMapper.selectById(roleId)
                ?: throw IllegalArgumentException("角色不存在：$roleId")
            roleHierarchyService.assertAssignableRole(role.roleLevel)
        }
    }
}
