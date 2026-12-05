package com.soofashion.mpts.module.user.service

import com.soofashion.mpts.module.user.dao.SysPermissionMapper
import com.soofashion.mpts.module.user.dao.SysRoleMapper
import com.soofashion.mpts.module.user.dao.SysRolePermissionMapper
import com.soofashion.mpts.module.user.dao.SysUserMapper
import com.soofashion.mpts.module.user.entity.SysPermissionEntity
import com.soofashion.mpts.module.user.vo.PermissionTreeNode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class SysPermissionService(
    private val sysPermissionMapper: SysPermissionMapper,
    private val sysRolePermissionMapper: SysRolePermissionMapper,
    private val sysRoleMapper: SysRoleMapper,
    private val sysUserMapper: SysUserMapper,
    private val roleHierarchyService: RoleHierarchyService
) {

    /**
     * 权限树：只包含当前登录用户已拥有的权限及其上级菜单，
     * 避免把无权分配的权限暴露到角色分配界面。
     */
    fun getPermissionTree(): List<PermissionTreeNode> {
        val all = sysPermissionMapper.selectAllOrdered()
        val visibleIds = visiblePermissionIds(all)
        val nodes = all.filter { it.id != null && it.id in visibleIds }.map { it.toTreeNode() }
        val map = nodes.associateBy { it.id }
        val roots = mutableListOf<PermissionTreeNode>()
        for (node in nodes) {
            if (node.parentId == 0L) {
                roots.add(node)
            } else {
                map[node.parentId]?.children?.add(node)
            }
        }
        return roots
    }

    fun getRolePermissionIds(roleId: Long): List<Long> {
        return sysRolePermissionMapper.selectPermissionIdsByRoleId(roleId)
    }

    @Transactional
    fun updateRolePermissions(roleId: Long, permissionIds: List<Long>) {
        val role = sysRoleMapper.selectById(roleId)
            ?: throw IllegalArgumentException("角色不存在：$roleId")
        roleHierarchyService.assertCanOperateLevel(role.roleLevel)

        val ownIds = currentPermissionIds()
        val requested = permissionIds.distinct()
        val denied = requested.filter { it !in ownIds }
        if (denied.isNotEmpty()) {
            val names = sysPermissionMapper.selectAllOrdered()
                .filter { it.id != null && denied.contains(it.id) }
                .map { it.name }
                .ifEmpty { denied.map { "ID $it" } }
            throw IllegalArgumentException("不能分配自己未拥有的权限：${names.joinToString("、")}")
        }

        // 角色上已存在、但当前账号无权管理的权限保持不变，避免编辑时被静默移除
        val preserved = sysRolePermissionMapper.selectPermissionIdsByRoleId(roleId)
            .filter { it !in ownIds }
        val finalIds = (requested + preserved).distinct()

        sysRolePermissionMapper.deleteByRoleId(roleId)
        for (pid in finalIds) {
            sysRolePermissionMapper.insert(roleId, pid)
        }
    }

    /** 当前用户拥有的权限 ID */
    private fun currentPermissionIds(): Set<Long> {
        return sysUserMapper.selectPermissionIdsByUserId(roleHierarchyService.currentUserId()).toSet()
    }

    /** 可见权限 = 自己拥有的权限 + 其祖先菜单（保证树形结构完整） */
    private fun visiblePermissionIds(all: List<SysPermissionEntity>): Set<Long> {
        val byId = all.associateBy { it.id!! }
        val visible = mutableSetOf<Long>()
        for (id in currentPermissionIds()) {
            var cursor: Long? = id
            while (cursor != null && cursor != 0L && visible.add(cursor)) {
                cursor = byId[cursor]?.parentId
            }
        }
        return visible
    }

    private fun SysPermissionEntity.toTreeNode() = PermissionTreeNode(
        id = id!!,
        parentId = parentId,
        name = name,
        code = code,
        type = type,
        path = path,
        status = status
    )
}
