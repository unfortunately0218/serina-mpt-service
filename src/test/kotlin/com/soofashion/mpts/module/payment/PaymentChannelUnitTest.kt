package com.soofashion.mpts.module.payment

import com.alipay.api.internal.util.AlipaySignature
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.util.Base64
import java.util.TreeMap
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 支付通道的纯逻辑单测：不依赖 Spring 容器、数据库与 OrderPaymentPort。
 * 覆盖：支付宝 RSA2 验签、金额元->分换算、微信 APIv3 AES-GCM 加解密方案。
 */
class PaymentChannelUnitTest {

    private fun genRsaKey(): KeyPair {
        val kg = KeyPairGenerator.getInstance("RSA")
        kg.initialize(2048)
        return kg.generateKeyPair()
    }

    private fun pkcs8(pair: KeyPair): String =
        Base64.getEncoder().encodeToString(pair.private.encoded)

    private fun x509(pair: KeyPair): String =
        Base64.getEncoder().encodeToString(pair.public.encoded)

    @Test
    fun `alipay rsa2 sign and verify roundtrip`() {
        val pair = genRsaKey()
        val params = linkedMapOf(
            "out_trade_no" to "O20260930001",
            "trade_no" to "ALI202609300001",
            "total_amount" to "0.01",
            "trade_status" to "TRADE_SUCCESS",
            "gmt_payment" to "2026-09-30 12:00:00"
        )
        // 与 rsaCheckV1 内部一致：按 key 升序拼接 key=value
        val content = TreeMap(params).entries.joinToString("&") { "${it.key}=${it.value}" }
        val sign = AlipaySignature.rsaSign(content, pkcs8(pair), "UTF-8", "RSA2")
        val toVerify = HashMap(params)
        toVerify["sign"] = sign
        toVerify["sign_type"] = "RSA2"

        // 正确签名应验签通过
        assertTrue(AlipaySignature.rsaCheckV1(toVerify, x509(pair), "UTF-8", "RSA2"))

        // 篡改金额应验签失败（SDK 验签不通过会抛异常，统一视为未通过）
        toVerify["total_amount"] = "9999.00"
        val tamperedOk = runCatching {
            AlipaySignature.rsaCheckV1(toVerify, x509(pair), "UTF-8", "RSA2")
        }.getOrDefault(false)
        assertFalse(tamperedOk)
    }

    @Test
    fun `yuan to fen conversion matches wechat native amount`() {
        fun fen(yuan: String): Int = BigDecimal(yuan).multiply(BigDecimal(100))
            .setScale(0, RoundingMode.HALF_UP).intValueExact()

        assertEquals(1, fen("0.01"))
        assertEquals(10000, fen("100.00"))
        assertEquals(12345, fen("123.45"))
    }

    @Test
    fun `wechat apiV3 aes-gcm encrypt decrypt roundtrip`() {
        // apiV3Key 为 32 字节
        val apiV3Key = "0123456789abcdef0123456789abcdef".toByteArray()
        val nonce = "123456789012".toByteArray() // 12 字节
        val associatedData = "transaction"
        val plaintext = """{"out_trade_no":"O1","transaction_id":"WX1","trade_state":"SUCCESS"}"""

        val key = SecretKeySpec(apiV3Key, "AES")
        // 加密
        val enc = Cipher.getInstance("AES/GCM/NoPadding")
        enc.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
        enc.updateAAD(associatedData.toByteArray())
        val ct = enc.doFinal(plaintext.toByteArray())

        // 解密（SDK NotificationParser 使用相同方案）
        val dec = Cipher.getInstance("AES/GCM/NoPadding")
        dec.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce))
        dec.updateAAD(associatedData.toByteArray())
        val out = String(dec.doFinal(ct))

        assertEquals(plaintext, out)
    }
}
