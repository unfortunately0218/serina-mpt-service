package com.soofashion.mpts.module.payment.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.payment.entity.PaymentRecordEntity
import org.apache.ibatis.annotations.Mapper

@Mapper
interface PaymentRecordMapper : BaseMapper<PaymentRecordEntity>
