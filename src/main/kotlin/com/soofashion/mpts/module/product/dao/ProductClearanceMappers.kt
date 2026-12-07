package com.soofashion.mpts.module.product.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.product.entity.ProductClearancePlanApproverEntity
import com.soofashion.mpts.module.product.entity.ProductClearancePlanEntity
import com.soofashion.mpts.module.product.entity.ProductClearancePlanStyleApprovalEntity
import com.soofashion.mpts.module.product.entity.ProductClearancePlanStyleEntity
import org.apache.ibatis.annotations.Mapper

@Mapper
interface ProductClearancePlanMapper : BaseMapper<ProductClearancePlanEntity>

@Mapper
interface ProductClearancePlanStyleMapper : BaseMapper<ProductClearancePlanStyleEntity>

@Mapper
interface ProductClearancePlanApproverMapper : BaseMapper<ProductClearancePlanApproverEntity>

@Mapper
interface ProductClearancePlanStyleApprovalMapper : BaseMapper<ProductClearancePlanStyleApprovalEntity>
