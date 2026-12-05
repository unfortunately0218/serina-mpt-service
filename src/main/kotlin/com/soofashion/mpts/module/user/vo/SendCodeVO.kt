package com.soofashion.mpts.module.user.vo

/**
 * 发送验证码响应 VO
 * @param verifyId 不透明验证 ID（登录时回传）
 * @param devCode 仅 log-only 模式返回，便于无凭证联调
 * @param expireSeconds 验证码有效期（秒）
 * @param resendIntervalSeconds 重发间隔（秒）
 */
data class SendCodeVO(
    val verifyId: String,
    val devCode: String? = null,
    val expireSeconds: Long,
    val resendIntervalSeconds: Long
)
