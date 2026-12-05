package com.soofashion.mpts.common.util

import com.soofashion.mpts.module.system.service.SysConfigService
import org.apache.commons.codec.binary.Base64
import org.springframework.stereotype.Component
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

@Component
class AESUtil(private val sysConfigService: SysConfigService) {

    fun encrypt(content: String): String {
        val key = sysConfigService.getValue("sign.aes.key")
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        val secretKey = SecretKeySpec(key.toByteArray(), "AES")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val encrypted = cipher.doFinal(content.toByteArray())
        return Base64.encodeBase64String(encrypted)
    }

    fun decrypt(content: String): String {
        val key = sysConfigService.getValue("sign.aes.key")
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        val secretKey = SecretKeySpec(key.toByteArray(), "AES")
        cipher.init(Cipher.DECRYPT_MODE, secretKey)
        val decrypted = cipher.doFinal(Base64.decodeBase64(content))
        return String(decrypted)
    }
}