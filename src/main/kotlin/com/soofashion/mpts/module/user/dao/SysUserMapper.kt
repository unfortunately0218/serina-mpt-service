package com.soofashion.mpts.module.user.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.user.entity.SysUserEntity
import com.soofashion.mpts.module.user.vo.UserMenuOptionRow
import org.apache.ibatis.annotations.Delete
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select
import org.apache.ibatis.annotations.Update

@Mapper
interface SysUserMapper : BaseMapper<SysUserEntity> {
    @Select("SELECT * FROM sys_user WHERE username = #{username}")
    fun selectByUsername(@Param("username") username: String): SysUserEntity?

    @Select("SELECT r.role_code FROM sys_user_role ur " +
            "LEFT JOIN sys_role r ON ur.role_id = r.id " +
            "WHERE ur.user_id = #{userId}")
    fun selectRoleCodesByUserId(@Param("userId") userId: Long): List<String>

    @Select("SELECT ur.role_id FROM sys_user_role ur WHERE ur.user_id = #{userId}")
    fun selectRoleIdsByUserId(@Param("userId") userId: Long): List<Long>

    @Insert("INSERT INTO sys_user_role(user_id, role_id) VALUES(#{userId}, #{roleId})")
    fun insertUserRole(@Param("userId") userId: Long, @Param("roleId") roleId: Long)

    @Delete("DELETE FROM sys_user_role WHERE user_id = #{userId}")
    fun deleteUserRolesByUserId(@Param("userId") userId: Long): Int

    @Delete("DELETE FROM sys_user_role WHERE role_id = #{roleId}")
    fun deleteUserRolesByRoleId(@Param("roleId") roleId: Long): Int

    @Select("SELECT COUNT(*) FROM sys_user_role WHERE role_id = #{roleId}")
    fun countUserRolesByRoleId(@Param("roleId") roleId: Long): Long

    @Select("SELECT DISTINCT p.code FROM sys_user_role ur " +
            "JOIN sys_role_permission rp ON rp.role_id = ur.role_id " +
            "JOIN sys_permission p ON p.id = rp.permission_id AND p.status = 1 " +
            "WHERE ur.user_id = #{userId}")
    fun selectPermissionCodesByUserId(@Param("userId") userId: Long): List<String>

    @Select("SELECT DISTINCT rp.permission_id FROM sys_user_role ur " +
            "JOIN sys_role_permission rp ON rp.role_id = ur.role_id " +
            "JOIN sys_permission p ON p.id = rp.permission_id AND p.status = 1 " +
            "WHERE ur.user_id = #{userId}")
    fun selectPermissionIdsByUserId(@Param("userId") userId: Long): List<Long>

    @Select("SELECT DISTINCT p.path FROM sys_user_role ur " +
            "JOIN sys_role_permission rp ON rp.role_id = ur.role_id " +
            "JOIN sys_permission p ON p.id = rp.permission_id AND p.status = 1 " +
            "WHERE ur.user_id = #{userId} AND p.type = 1 AND p.path IS NOT NULL AND p.path <> ''")
    fun selectMenuPathsByUserId(@Param("userId") userId: Long): List<String>

    @Select("SELECT MIN(r.role_level) FROM sys_user_role ur " +
            "JOIN sys_role r ON r.id = ur.role_id " +
            "WHERE ur.user_id = #{userId}")
    fun selectMinRoleLevelByUserId(@Param("userId") userId: Long): Int?

    /** 当前账号可管理的菜单节点（仅 type=1 的菜单权限） */
    @Select("SELECT DISTINCT p.id, p.parent_id AS parentId, p.name, p.path " +
            "FROM sys_user_role ur " +
            "JOIN sys_role_permission rp ON rp.role_id = ur.role_id " +
            "JOIN sys_permission p ON p.id = rp.permission_id AND p.status = 1 " +
            "WHERE ur.user_id = #{userId} AND p.type = 1 AND p.path IS NOT NULL AND p.path <> '' " +
            "ORDER BY p.parent_id, p.id")
    fun selectMenuOptionsByUserId(@Param("userId") userId: Long): List<UserMenuOptionRow>

    @Select("SELECT hidden_menu_paths FROM sys_user WHERE id = #{userId}")
    fun selectHiddenMenuPaths(@Param("userId") userId: Long): String?

    @Update("UPDATE sys_user SET hidden_menu_paths = #{hiddenMenuPaths} WHERE id = #{userId}")
    fun updateHiddenMenuPaths(
        @Param("userId") userId: Long,
        @Param("hiddenMenuPaths") hiddenMenuPaths: String?
    ): Int
}
