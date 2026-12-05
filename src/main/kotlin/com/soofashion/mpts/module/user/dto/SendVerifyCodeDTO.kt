package com.soofashion.mpts.module.user.dto

data class SendVerifyCodeDTO(
    val contactId: String,
    val encryptAesKey: String,
    val rsaKey: String
)