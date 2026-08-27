package com.su.downloader.engine

import com.su.downloader.data.model.AppConfig
import java.net.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyPolicyTest {
    private val proxyConfig = AppConfig(
        proxyEnabled = true,
        proxyType = "http",
        proxyUrl = "127.0.0.1:7890",
    )

    @Test
    fun `domestic pages and cdns stay direct`() {
        listOf(
            "https://www.bilibili.com/video/BV1example",
            "https://i0.hdslb.com/bfs/archive/cover.jpg",
            "https://www.douyin.com/video/123",
            "https://p3.douyinpic.com/example.jpg",
            "https://www.xiaohongshu.com/explore/example",
            "https://sns-webpic-qc.xhscdn.com/example.jpg",
            "https://www.example.cn/video",
        ).forEach { url ->
            assertFalse(url, ProxyPolicy.shouldUseProxy(proxyConfig, url))
            assertEquals(Proxy.NO_PROXY, ProxyPolicy.javaProxy(proxyConfig, url))
        }
    }

    @Test
    fun `site identity wins when resource host is unfamiliar`() {
        assertFalse(
            ProxyPolicy.shouldUseProxy(
                proxyConfig,
                "https://new-cdn.example.com/cover.jpg",
                site = "Bilibili",
            ),
        )
    }

    @Test
    fun `overseas and unknown sites use configured proxy`() {
        listOf(
            "https://www.youtube.com/watch?v=example",
            "https://i.ytimg.com/vi/example/hqdefault.jpg",
            "https://x.com/user/status/123",
            "https://unknown.example/video",
        ).forEach { url ->
            assertTrue(url, ProxyPolicy.shouldUseProxy(proxyConfig, url))
            assertEquals(Proxy.Type.HTTP, ProxyPolicy.javaProxy(proxyConfig, url).type())
        }
    }

    @Test
    fun `disabled proxy and local resources never use proxy`() {
        assertFalse(ProxyPolicy.shouldUseProxy(AppConfig(), "https://youtube.com/watch?v=example"))
        assertFalse(ProxyPolicy.shouldUseProxy(proxyConfig, "file:///storage/emulated/0/cover.jpg"))
        assertFalse(ProxyPolicy.shouldUseProxy(proxyConfig, "content://media/external/images/1"))
    }

    @Test
    fun `endpoint applies scheme and default ports`() {
        val http = ProxyPolicy.endpoint(proxyConfig)
        assertEquals("http", http.scheme)
        assertEquals("127.0.0.1", http.host)
        assertEquals(7890, http.port)
        assertEquals("http://127.0.0.1:7890", http.ytDlpUrl)

        val socks = ProxyPolicy.endpoint(proxyConfig.copy(proxyType = "socks5", proxyUrl = "proxy.example"))
        assertEquals(1080, socks.port)
        assertEquals(Proxy.Type.SOCKS, socks.javaProxy.type())
    }

    @Test
    fun `validation rejects missing host and accepts normal address`() {
        assertNull(ProxyPolicy.validationError(proxyConfig))
        assertTrue(ProxyPolicy.validationError(proxyConfig.copy(proxyUrl = ""))!!.isNotBlank())
        assertTrue(ProxyPolicy.validationError(proxyConfig.copy(proxyUrl = "http://:7890"))!!.isNotBlank())
    }
}
