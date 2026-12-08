package com.soofashion.mpts.common.config

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 系统配置敏感值落库加密（AES-256-GCM）。
 *
 * - 主密钥优先取环境变量 `MPTS_CONFIG_SECRET`（Base64）或 JVM 参数 `-Dmpts.config.secret-file=...`；
 * - 都未提供时首次启动自动生成 `config/.mpts-config-secret`，之后一直复用；
 * - 历史明文值不带前缀，读取时原样返回，仅在下次写入时加密，不影响已存储的凭证。
 */
@Component
class ConfigSecretCipher(
    @Value("\${mpts.config.secret-file:config/.mpts-config-secret}") secretFile: String
) {

    private val log = LoggerFactory.getLogger(ConfigSecretCipher::class.java)

    private val key: SecretKeySpec by lazy {
        val env = System.getenv("MPTS_CONFIG_SECRET")?.trim().orEmpty()
        val bytes = if (env.isNotEmpty()) decodeKey(env) else loadOrCreateFile(Paths.get(secretFile))
        SecretKeySpec(bytes, "AES")
    }

    private val secureRandom = SecureRandom()

    fun isEncrypted(value: String): Boolean = value.startsWith(PREFIX)

    fun encrypt(plain: String): String {
        val iv = ByteArray(IV_LENGTH).also(secureRandom::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return PREFIX + Base64.getEncoder().encodeToString(iv + encrypted)
    }

    /** 历史明文原样返回；解密失败（密钥变更等）也返回原文并告警，避免拖垮无关业务 */
    fun decrypt(value: String): String {
        if (!isEncrypted(value)) return value
        return try {
            val raw = Base64.getDecoder().decode(value.removePrefix(PREFIX))
            require(raw.size > IV_LENGTH)
            val iv = raw.copyOfRange(0, IV_LENGTH)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(raw.copyOfRange(IV_LENGTH, raw.size)), Charsets.UTF_8)
        } catch (e: Exception) {
            log.error("配置值解密失败，请检查主密钥（MPTS_CONFIG_SECRET / config/.mpts-config-secret）: {}", e.message)
            value
        }
    }

    /** 敏感 key 写入前加密；空值与已加密值原样返回 */
    fun protect(key: String, value: String): String {
        if (value.isBlank() || isEncrypted(value)) return value
        if (!com.soofashion.mpts.common.util.SysConfigSensitivity.isSensitive(key)) return value
        return encrypt(value)
    }

    private fun decodeKey(raw: String): ByteArray {
        val bytes = runCatching { Base64.getDecoder().decode(raw) }.getOrNull()
            ?: throw IllegalStateException("MPTS_CONFIG_SECRET 需为 Base64 编码的 32 字节密钥")
        require(bytes.size == 32) { "MPTS_CONFIG_SECRET 长度必须为 32 字节（当前 ${bytes.size}）" }
        return bytes
    }

    private fun loadOrCreateFile(path: Path): ByteArray {
        val absolute = path.toAbsolutePath().normalize()
        if (Files.exists(absolute)) {
            val raw = Files.readString(absolute).trim()
            return decodeKey(raw)
        }
        val generated = ByteArray(32).also(secureRandom::nextBytes)
        runCatching {
            absolute.parent?.let { Files.createDirectories(it) }
            Files.writeString(absolute, Base64.getEncoder().encodeToString(generated))
        }.onFailure {
            log.error("主密钥文件写入失败 {}：{}", absolute, it.message)
        }
        log.warn("已生成新的配置加密主密钥文件：{}，请纳入备份；丢失后加密配置将无法解密", absolute)
        return generated
    }

    companion object {
        const val PREFIX = "enc:v1:"
        private const val IV_LENGTH = 12
        private const val TAG_BITS = 128
    }
}
