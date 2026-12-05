package com.soofashion.mpts.module.user.service

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper
import com.baomidou.mybatisplus.extension.plugins.pagination.Page
import com.soofashion.mpts.module.user.dao.SysRoleMapper
import com.soofashion.mpts.module.user.dao.SysRolePermissionMapper
import com.soofashion.mpts.module.user.dao.SysUserMapper
import com.soofashion.mpts.module.user.dto.RoleCreateDTO
import com.soofashion.mpts.module.user.dto.RoleUpdateDTO
import com.soofashion.mpts.module.user.entity.SysRoleEntity
import com.soofashion.mpts.module.user.vo.RoleVO
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.Locale

@Service
class SysRoleService(
    private val sysRoleMapper: SysRoleMapper,
    private val sysUserMapper: SysUserMapper,
    private val sysRolePermissionMapper: SysRolePermissionMapper,
    private val roleHierarchyService: RoleHierarchyService
) {

    /**
     * 可分配角色（用户分配角色下拉）：仅返回身份等级低于当前登录用户的角色
     */
    fun list(): List<RoleVO> {
        val currentLevel = roleHierarchyService.currentLevel()
        return sysRoleMapper.selectList(
            QueryWrapper<SysRoleEntity>()
                .gt("role_level", currentLevel)
                .orderByAsc("role_level")
                .orderByAsc("id")
        ).map { it.toVO() }
    }

    /**
     * 角色分页（可选 roleName / roleCode 模糊搜索）
     */
    fun page(
        pageNum: Long,
        pageSize: Long,
        roleName: String? = null,
        roleCode: String? = null
    ): Page<RoleVO> {
        val wrapper = QueryWrapper<SysRoleEntity>()
            .like(!roleName.isNullOrBlank(), "role_name", roleName?.trim())
            .like(!roleCode.isNullOrBlank(), "role_code", roleCode?.trim())
            .orderByAsc("role_level")
            .orderByAsc("id")

        val page = Page<SysRoleEntity>(pageNum, pageSize)
        val result = sysRoleMapper.selectPage(page, wrapper)

        val vos = result.records.map { it.toVO() }
        val voPage = Page<RoleVO>(pageNum, pageSize, result.total)
        voPage.records = vos
        return voPage
    }

    /**
     * 新建角色（roleCode 唯一；等级必须低于当前登录用户）
     */
    fun create(request: RoleCreateDTO): Long {
        if (request.roleName.isBlank()) throw IllegalArgumentException("角色名称(roleName)不能为空")
        val roleCode = normalizeRoleCode(request.roleCode)
        if (sysRoleMapper.selectCount(
                QueryWrapper<SysRoleEntity>().eq("role_code", roleCode)
            ) > 0
        ) {
            throw IllegalArgumentException("角色编码已存在：$roleCode")
        }

        val currentLevel = roleHierarchyService.currentLevel()
        val roleLevel = request.roleLevel ?: defaultLevelFor(currentLevel)
        validateRoleLevel(roleLevel)
        roleHierarchyService.assertAssignableRole(roleLevel)

        val entity = SysRoleEntity(
            roleName = request.roleName.trim(),
            roleCode = roleCode,
            roleLevel = roleLevel,
            description = request.description?.trim()
        )
        sysRoleMapper.insert(entity)
        return entity.id ?: throw IllegalStateException("角色ID生成失败")
    }

    /**
     * 更新角色（不能操作等级不高于自己的角色）
     */
    fun update(id: Long, request: RoleUpdateDTO): Boolean {
        val exist = sysRoleMapper.selectById(id) ?: throw IllegalArgumentException("角色不存在：$id")
        roleHierarchyService.assertCanOperateLevel(exist.roleLevel)

        val newRoleCode = request.roleCode?.let(::normalizeRoleCode)
        if (newRoleCode != null && sysRoleMapper.selectCount(
                QueryWrapper<SysRoleEntity>()
                    .eq("role_code", newRoleCode)
                    .ne("id", id)
            ) > 0
        ) {
            throw IllegalArgumentException("角色编码已存在：$newRoleCode")
        }

        val newRoleLevel = request.roleLevel ?: exist.roleLevel
        validateRoleLevel(newRoleLevel)
        roleHierarchyService.assertAssignableRole(newRoleLevel)

        val patch = SysRoleEntity(
            id = id,
            roleName = request.roleName ?: exist.roleName,
            roleCode = newRoleCode ?: exist.roleCode,
            roleLevel = newRoleLevel,
            description = request.description ?: exist.description
        )
        return sysRoleMapper.updateById(patch) > 0
    }

    /**
     * 删除角色；仍有用户关联则报错，并清理已存在的关联
     */
    @Transactional
    fun delete(id: Long): Boolean {
        val exist = sysRoleMapper.selectById(id) ?: throw IllegalArgumentException("角色不存在：$id")
        roleHierarchyService.assertCanOperateLevel(exist.roleLevel)
        val userCount = sysUserMapper.countUserRolesByRoleId(id)
        if (userCount > 0) {
            throw IllegalArgumentException("该角色仍有 $userCount 个用户关联，无法删除")
        }
        sysUserMapper.deleteUserRolesByRoleId(id)
        sysRolePermissionMapper.deleteByRoleId(id)
        return sysRoleMapper.deleteById(id) > 0
    }

    /**
     * 角色编码规范化：仅允许字母和下划线，自动大写并补 ROLE_ 前缀
     */
    private fun normalizeRoleCode(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) throw IllegalArgumentException("角色编码(roleCode)不能为空")
        if (!ROLE_CODE_CHARS.matches(trimmed)) {
            throw IllegalArgumentException("角色编码只能包含字母和下划线：$trimmed")
        }
        val upper = trimmed.uppercase(Locale.ROOT)
        val code = if (upper.startsWith("ROLE_")) upper else "ROLE_$upper"
        if (!ROLE_CODE_FORMAT.matches(code)) {
            throw IllegalArgumentException("角色编码必须包含字母：$trimmed")
        }
        if (code.length > 50) throw IllegalArgumentException("角色编码长度不能超过 50 个字符")
        return code
    }

    private fun defaultLevelFor(currentLevel: Int): Int {
        if (currentLevel >= MAX_ROLE_LEVEL) {
            throw IllegalArgumentException("当前账号没有可配置的角色等级")
        }
        return currentLevel + 1
    }

    private fun validateRoleLevel(roleLevel: Int) {
        if (roleLevel !in 0..MAX_ROLE_LEVEL) {
            throw IllegalArgumentException("身份等级需在 0-$MAX_ROLE_LEVEL 之间，数字越小权限越大")
        }
    }

    private fun SysRoleEntity.toVO() = RoleVO(
        id = id!!,
        roleName = roleName,
        roleCode = roleCode,
        roleLevel = roleLevel,
        description = description
    )

    companion object {
        private val ROLE_CODE_CHARS = Regex("^[A-Za-z_]+$")
        private val ROLE_CODE_FORMAT = Regex("^ROLE_[A-Z_]*[A-Z][A-Z_]*$")
        private const val MAX_ROLE_LEVEL = RoleHierarchyService.NO_ROLE_LEVEL - 1
    }
}