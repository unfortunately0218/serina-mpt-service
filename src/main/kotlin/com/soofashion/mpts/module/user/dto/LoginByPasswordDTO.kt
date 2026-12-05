package com.soofashion.mpts.module.user.dto

data class LoginByPasswordDTO(
    val account: String,
    val password: String,
    val rsaKey: String,
    val encryptAesKey: String
)
