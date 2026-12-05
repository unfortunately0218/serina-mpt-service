package com.soofashion.mpts.module.user.dto

data class LoginByCodeDTO(
    val code: String,
    val id: String,
    val rsaKey: String,
    val encryptAesKey: String
)