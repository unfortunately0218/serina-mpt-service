package com.soofashion.mpts.module.user.vo

data class LoginTokenVo(
    val refreshToken: String,
    val expireAt: Long,
    val accessToken: String,
    val accessExpireAt: Long,
    val backendTag: Boolean? = null
)