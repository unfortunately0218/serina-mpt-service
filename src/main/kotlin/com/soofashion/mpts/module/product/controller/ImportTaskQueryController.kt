package com.soofashion.mpts.module.product.controller

import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.product.dao.ImportTaskMapper
import com.soofashion.mpts.module.product.entity.ImportTaskEntity
import com.soofashion.mpts.module.user.security.CustomUserDetails
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * 通用导入任务查询（前端提交异步导入后轮询用）
 *
 * 所有异步导入（电商日报、店铺目标、站外销售、线下对账、活动计划、商品资料等）
 * 都写同一张 import_task，这里按 id 返回状态与结果 JSON。
 */
@RestController
@RequestMapping("/api/import-tasks")
class ImportTaskQueryController(
    private val importTaskMapper: ImportTaskMapper
) {

    @GetMapping("/{id}")
    fun get(@PathVariable id: Long): ResponseResult<ImportTaskEntity> {
        return try {
            val task = importTaskMapper.selectById(id)
                ?: return ResponseResult.error("导入任务不存在或已被清理")
            val auth = SecurityContextHolder.getContext().authentication
            val user = auth?.principal as? CustomUserDetails
            val isAdmin = auth?.authorities?.any { it.authority == "ROLE_ADMIN" } == true
            if (!isAdmin && task.createdBy.isNotBlank() && task.createdBy != user?.username) {
                return ResponseResult.error("无权查看该导入任务")
            }
            ResponseResult.success(task)
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询导入任务失败")
        }
    }
}
