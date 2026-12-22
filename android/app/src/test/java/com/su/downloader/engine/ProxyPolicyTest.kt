package com.su.downloader.engine

import com.su.downloader.data.model.AppConfig
import java.net.Proxy
import java.net.ProxySelector
import java.net.URI
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
            "https://lf3-cdn-tos.bytegoofy.com/obj/goofy/douyin/app.js",
            "https://lf-cdn-tos.bytescm.com/obj/static/sdk.js",
            "https://lf-static.bytetos.com/obj/tos/bundle.js",
            "https://lf-c-flwb.bytetos.com/obj/rc/a.js",
            "https://sf-tb-sg.bytecdntp.com/obj/cdn/a.js",
            "https://lf.bytegecko.com/obj/gecko/a.js",
            "https://api.zijieapi.com/service/settings",
            "https://v3-dy-o.zjcdn.com/video.mp4",
            "https://v26.douyincdn.com/video.mp4",
            "https://is.snssdk.com/service/2/abtest_config",
            "https://lf-source.bdxiguastatic.com/obj/player.js",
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
            "https://www.tiktok.com/@user/video/123",
            "https://sf16-scmcdn-va.ibytedtos.com/obj/tiktok-web/a.js",
            "https://v16-webapp.tiktokcdn.com/video.mp4",
            "https://mon.byteoversea.com/monitor_browser/collect",
            "https://notdouyin.com/video/1",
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
    fun `webView bypass rules use exact domain and subdomain wildcards without TikTok domains`() {
        val rules = ProxyPolicy.webViewBypassRules()
        assertTrue(rules.contains("douyin.com"))
        assertTrue(rules.contains("*.douyin.com"))
        assertTrue(rules.contains("bytegoofy.com"))
        assertTrue(rules.contains("*.bytegoofy.com"))
        assertTrue(rules.contains("*.cn"))
        assertFalse(rules.contains("*douyin.com"))
        assertFalse(rules.contains("ibytedtos.com"))
        assertFalse(rules.contains("*.ibytedtos.com"))
        assertFalse(rules.contains("bytedance.com"))
    }

    @Test
    fun `validation rejects missing host and accepts normal address`() {
        assertNull(ProxyPolicy.validationError(proxyConfig))
        assertTrue(ProxyPolicy.validationError(proxyConfig.copy(proxyUrl = ""))!!.isNotBlank())
        assertTrue(ProxyPolicy.validationError(proxyConfig.copy(proxyUrl = "http://:7890"))!!.isNotBlank())
    }

    @Test
    fun `withUpdateProxy uses temporary ProxySelector without mutating JVM proxy host properties`() = runBlocking {
        val keys = listOf(
            "http.proxyHost", "http.proxyPort",
            "https.proxyHost", "https.proxyPort",
            "socksProxyHost", "socksProxyPort",
        )
        val previousProps = keys.associateWith(System::getProperty)
        val originalSelector = ProxySelector.getDefault()
        val githubUri = URI("https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest")
        val douyinUri = URI("https://www.douyin.com/video/123")
        val socketUri = URI("socket://192.168.1.5:2080")
        val cases = listOf(
            proxyConfig.copy(proxyType = "socks5", proxyUrl = "127.0.0.1:2080") to Proxy.Type.SOCKS,
            proxyConfig.copy(proxyType = "http", proxyUrl = "127.0.0.1:7890") to Proxy.Type.HTTP,
        )
        try {
            keys.forEach(System::clearProperty)
            for ((config, expectedType) in cases) {
                ProxyPolicy.withUpdateProxy(config) {
                    val active = ProxySelector.getDefault()
                    assertEquals(expectedType, active.select(githubUri).single().type())
                    assertEquals(Proxy.NO_PROXY, active.select(douyinUri).single())
                    assertEquals(Proxy.NO_PROXY, active.select(socketUri).single())
                    keys.forEach { key -> assertNull(key, System.getProperty(key)) }
                }
                assertSame(originalSelector, ProxySelector.getDefault())

                val failed = runCatching {
                    ProxyPolicy.withUpdateProxy(config) { error("boom") }
                }
                assertTrue(failed.isFailure)
                assertSame(originalSelector, ProxySelector.getDefault())
                keys.forEach { key -> assertNull(key, System.getProperty(key)) }
            }
        } finally {
            ProxySelector.setDefault(originalSelector)
            previousProps.forEach { (key, value) ->
                if (value == null) System.clearProperty(key) else System.setProperty(key, value)
            }
        }
    }

    @Test
    fun `withUpdateProxy leaves default ProxySelector untouched when proxy is disabled`() = runBlocking {
        val originalSelector = ProxySelector.getDefault()
        val result = ProxyPolicy.withUpdateProxy(AppConfig(proxyEnabled = false)) {
            assertSame(originalSelector, ProxySelector.getDefault())
            "ok"
        }
        assertEquals("ok", result)
        assertSame(originalSelector, ProxySelector.getDefault())
    }
}
