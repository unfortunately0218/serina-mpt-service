package com.soofashion.mpts.module.user.dao

import org.apache.ibatis.annotations.Delete
import org.apache.ibatis.annotations.Insert
import org.apache.ibatis.annotations.Mapper
import org.apache.ibatis.annotations.Param
import org.apache.ibatis.annotations.Select

@Mapper
interface SysRolePermissionMapper {

    @Select("SELECT permission_id FROM sys_role_permission WHERE role_id = #{roleId}")
    fun selectPermissionIdsByRoleId(@Param("roleId") roleId: Long): List<Long>

    @Insert("INSERT INTO sys_role_permission(role_id, permission_id) VALUES(#{roleId}, #{permissionId})")
    fun insert(@Param("roleId") roleId: Long, @Param("permissionId") permissionId: Long)

    @Delete("DELETE FROM sys_role_permission WHERE role_id = #{roleId}")
    fun deleteByRoleId(@Param("roleId") roleId: Long): Int
}
