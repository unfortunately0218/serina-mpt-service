package com.soofashion.mpts.module.aikucun

import com.soofashion.mpts.module.aikucun.client.AikucunSigner
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * 爱库存网关签名官方样本（appid=APP appsecret=SECRET noncestr=NON version=1.0
 * timestamp=1591606159 interfaceName=aikucun.item.add），5 组必须全等。
 */
class AikucunSignerTest {

    private companion object {
        const val APP_ID = "APP"
        const val APP_SECRET = "SECRET"
        const val NONCE = "NON"
        const val TIMESTAMP = "1591606159"
        const val INTERFACE = "aikucun.item.add"
    }

    private fun sign(
        bodyJson: String? = null,
        queryParams: Map<String, String> = emptyMap(),
        accessToken: String? = null
    ) = AikucunSigner.buildSign(
        appId = APP_ID,
        appSecret = APP_SECRET,
        interfaceName = INTERFACE,
        timestamp = TIMESTAMP,
        nonce = NONCE,
        bodyJson = bodyJson,
        queryParams = queryParams,
        accessToken = accessToken
    )

    @Test
    fun `1 no body sign matches official sample`() {
        val r = sign()
        assertEquals(
            "appid=APP&appsecret=SECRET&format=json&interfaceName=aikucun.item.add&noncestr=NON&timestamp=1591606159&version=1.0",
            r.raw
        )
        assertEquals("21cd055cb5b44bf66725938f8ab931af54f84797", r.sign)
    }

    @Test
    fun `2 body empty object sign matches official sample`() {
        val r = sign(bodyJson = "{}")
        assertEquals("fa7c2c057fb1272e698a4a9ad0126fb0c1beed8a", r.sign)
    }

    @Test
    fun `3 body a equals 1 sign matches official sample`() {
        val r = sign(bodyJson = """{"a":"1"}""")
        assertEquals("76a9abe8646ac31e950b18d0ca79844ba8fe99ad", r.sign)
    }

    @Test
    fun `4 body brandId prodName sign matches official sample`() {
        val r = sign(bodyJson = """{"brandId":"123","prodName":"test"}""")
        assertEquals("16ec3fb0a436f50df5c85906c615173ca56fd073", r.sign)
    }

    @Test
    fun `5 GET query a equals 1 sign matches official sample`() {
        val r = sign(queryParams = mapOf("a" to "1"))
        // a 排在 appid 之前
        assertEquals(
            "a=1&appid=APP&appsecret=SECRET&format=json&interfaceName=aikucun.item.add&noncestr=NON&timestamp=1591606159&version=1.0",
            r.raw
        )
        assertEquals("8bc754661f788e9c5a2a872eafa66966d18b98c4", r.sign)
    }
}
