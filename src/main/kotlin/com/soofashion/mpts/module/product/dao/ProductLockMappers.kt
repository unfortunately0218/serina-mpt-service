package com.soofashion.mpts.module.product.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.product.entity.ProductExclusiveEntity
import com.soofashion.mpts.module.product.entity.ProductLockPlatformGrantEntity
import com.soofashion.mpts.module.product.entity.ProductLockPlatformPrefEntity
import com.soofashion.mpts.module.product.entity.ProductReservedEntity
import org.apache.ibatis.annotations.Mapper

@Mapper
interface ProductExclusiveMapper : BaseMapper<ProductExclusiveEntity>

@Mapper
interface ProductReservedMapper : BaseMapper<ProductReservedEntity>

@Mapper
interface ProductLockPlatformPrefMapper : BaseMapper<ProductLockPlatformPrefEntity>

@Mapper
interface ProductLockPlatformGrantMapper : BaseMapper<ProductLockPlatformGrantEntity>
