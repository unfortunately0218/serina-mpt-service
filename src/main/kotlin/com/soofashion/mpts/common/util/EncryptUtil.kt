package com.soofashion.mpts.common.util

import cn.hutool.crypto.SecureUtil
import cn.hutool.crypto.asymmetric.KeyType
import cn.hutool.crypto.asymmetric.RSA
import com.soofashion.mpts.module.system.service.SysConfigService
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.stereotype.Component

@Component
class EncryptUtil(
    private val sysConfigService: SysConfigService
) {
    private val bCrypt = BCryptPasswordEncoder()

    // 生成 RSA 密钥对
    fun generateRsaKey(): Pair<String, String> {
        val rsa = RSA()
        return rsa.publicKeyBase64 to rsa.privateKeyBase64
    }

    // RSA 公钥加密
    fun rsaEncrypt(publicKey: String, data: String): String {
        val rsa = RSA(null, publicKey)
        return rsa.encryptBase64(data, KeyType.PublicKey)
    }

    // RSA 私钥解密
    fun rsaDecrypt(privateKey: String, data: String): String {
        val rsa = RSA(privateKey, null)
        return rsa.decryptStr(data, KeyType.PrivateKey)
    }

    // 生成随机 AES 密钥（16位字符串）
    fun getAesKeyStr(): String {
        return sysConfigService.getValue("sign.aes.key")
    }

    // AES 加密（使用字符串密钥）
    fun aesEncrypt(key: String, data: String): String {
        return SecureUtil.aes(key.toByteArray()).encryptBase64(data)
    }

    // AES 解密（使用字符串密钥）
    fun aesDecrypt(key: String, data: String): String {
        return SecureUtil.aes(key.toByteArray()).decryptStr(data)
    }

    // BCrypt 密码加密
    fun bcryptEncrypt(password: String): String? {
        return bCrypt.encode(password)
    }

    // BCrypt 校验
    fun bcryptMatch(password: String, encodedPassword: String): Boolean {
        return bCrypt.matches(password, encodedPassword)
    }
}