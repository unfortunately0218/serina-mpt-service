package com.soofashion.mpts.module.system.vo

import com.soofashion.mpts.module.sign.entity.AppSecretEntity
import java.time.ZoneId

data class AppSecretVO(
    val appId: String,
    val appSecret: String,
    val expireTime: Long
) {
    companion object {
        fun from(appSecret: AppSecretEntity): AppSecretVO {
            // 处理时间 -> 时间戳
            val expireTimestamp = appSecret.expireTime
                ?.atZone(ZoneId.systemDefault())
                ?.toInstant()
                ?.toEpochMilli() // 13位毫秒级时间戳
                ?: System.currentTimeMillis()

            return AppSecretVO(
                appSecret.appId ?: "",
                appSecret.appSecret ?: "",
                expireTimestamp
            )
        }
    }
}
