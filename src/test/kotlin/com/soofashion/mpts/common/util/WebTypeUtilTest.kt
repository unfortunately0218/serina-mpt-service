package com.soofashion.mpts.common.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class WebTypeUtilTest {
    private val frontend = WebTypeUtil.splitHosts("https://serina.soofashion.cn,https://cddns.soofashion.cn")
    private val backend = WebTypeUtil.splitHosts("https://serinaserver.soofashion.cn")

    @Test
    fun `公网前端域名按前端类型放行`() {
        assertEquals(
            "frontend",
            WebTypeUtil.classifyOrigin("https://serina.soofashion.cn", backend, frontend, false)
        )
    }

    @Test
    fun `旧内网开发地址在生产被拒绝`() {
        assertFailsWith<RuntimeException> {
            WebTypeUtil.classifyOrigin("http://192.168.0.135:3006", backend, frontend, false)
        }
    }

    @Test
    fun `端口与大小写归一后精确匹配`() {
        assertEquals(
            "frontend",
            WebTypeUtil.classifyOrigin("HTTPS://Serina.SooFashion.cn:443", backend, frontend, false)
        )
    }

    @Test
    fun `后端域名归类为 backend`() {
        assertEquals(
            "backend",
            WebTypeUtil.classifyOrigin("https://serinaserver.soofashion.cn", backend, frontend, false)
        )
    }

    @Test
    fun `未配置域名时不限制来源`() {
        assertEquals(
            "backend",
            WebTypeUtil.classifyOrigin("https://any.example.com", emptySet(), emptySet(), false)
        )
    }

    @Test
    fun `开发环境不做来源限制`() {
        assertEquals(
            "backend",
            WebTypeUtil.classifyOrigin("https://any.example.com", backend, frontend, true)
        )
    }

    @Test
    fun `拆分多域名配置`() {
        assertEquals(
            setOf("a.com", "b.com", "c.com"),
            WebTypeUtil.splitHosts(" https://A.com ; http://b.com:8080\nhttps://c.com/path ")
        )
    }
}
