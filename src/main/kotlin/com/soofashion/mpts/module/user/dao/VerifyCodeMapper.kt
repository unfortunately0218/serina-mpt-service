package com.soofashion.mpts.module.user.dao

import com.baomidou.mybatisplus.core.mapper.BaseMapper
import com.soofashion.mpts.module.user.entity.VerifyCodeEntity

/**
 * 验证码审计表 Mapper。
 *
 * 鉴权判定以 Redis 为准，此处仅用于发送审计落库（BaseMapper.insert），
 * 不再持有 selectLatestById / markAsUsed 之类的自定义语句，避免 MyBatis 绑定异常。
 */
interface VerifyCodeMapper : BaseMapper<VerifyCodeEntity>
