package com.soofashion.mpts.module.product.controller

import com.soofashion.mpts.common.annotation.OperationLog
import com.soofashion.mpts.common.annotation.RequiresPermission
import com.soofashion.mpts.common.vo.ResponseResult
import com.soofashion.mpts.module.product.service.ProductSalesTierService
import com.soofashion.mpts.module.product.vo.SalesTierCalcVO
import com.soofashion.mpts.module.product.vo.SalesTierStatusVO
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * 商品销售分层接口
 *
 * 计算为显式动作：前端先展示分层标准，用户确认后调用本接口全量重算并落库。
 */
@RestController
@RequestMapping("/api/product/sales-tier")
class ProductSalesTierController(
    private val productSalesTierService: ProductSalesTierService
) {

    /**
     * 上次计算时间与已计算款数（工具栏展示“上次计算时间”）
     */
    @GetMapping("/status")
    fun status(): ResponseResult<SalesTierStatusVO> {
        return try {
            ResponseResult.success(productSalesTierService.status())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "查询销售分层状态失败")
        }
    }

    /**
     * 全量计算销售分层（按款号），返回各分层命中数量
     */
    @OperationLog(module = "商品管理", action = "计算销售分层")
    @RequiresPermission("product:list:tier-calc")
    @PostMapping("/calc")
    fun calc(): ResponseResult<SalesTierCalcVO> {
        return try {
            ResponseResult.success(productSalesTierService.calc())
        } catch (e: Exception) {
            ResponseResult.error(e.message ?: "计算销售分层失败")
        }
    }
}
