package com.su.downloader.engine

import com.su.downloader.data.model.AppConfig
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.atomic.AtomicReference

/**
 * 应用网络代理的唯一分流策略：国内站点与本地资源直连，其余站点在代理开启时走代理。
 *
 * 页面域名和 CDN 域名都集中维护在这里，避免 yt-dlp、直连下载、WebView 和 Coil 各自判断。
 */
object ProxyPolicy {
    private val domesticSiteNames = setOf(
        "bilibili", "b站", "哔哩哔哩",
        "douyin", "抖音",
        "xiaohongshu", "小红书",
    )

    private val domesticHostSuffixes = setOf(
        // Bilibili 页面、短链、图片与视频 CDN
        "bilibili.com", "b23.tv", "hdslb.com", "bilivideo.com", "acgvideo.com",
        // 抖音页面、短链、静态脚本与图片/视频 CDN（避免加入 TikTok 共用海外域）
        "douyin.com", "iesdouyin.com", "douyinpic.com", "douyinvod.com",
        "douyinstatic.com", "douyincdn.com", "byteimg.com", "pstatp.com", "amemv.com",
        "bytegoofy.com", "bytescm.com", "bytetos.com", "bytecdntp.com", "bytegecko.com",
        "zijieapi.com", "zjcdn.com", "snssdk.com", "bdxiguastatic.com",
        // 小红书页面、短链与 CDN
        "xiaohongshu.com", "xhslink.com", "xhslink.cn", "xhscdn.com", "xhscdn.net",
        // yt-dlp 可能通过通用解析器处理的常见国内站点
        "weibo.com", "weibo.cn", "sina.com.cn", "sinaimg.cn",
        "kuaishou.com", "gifshow.com", "kwaicdn.com",
        "ixigua.com", "toutiao.com", "toutiaocdn.com",
        "youku.com", "ykimg.com", "iqiyi.com", "qiyipic.com",
        "qq.com", "gtimg.com", "qpic.cn", "mgtv.com", "hunantv.com",
        "douyu.com", "douyucdn.cn", "huya.com", "msstatic.com",
        "zhihu.com", "zhimg.com", "acfun.cn", "aixifan.com",
        "163.com", "126.net",
    )

    private val localSchemes = setOf("file", "content", "android.resource", "data", "blob", "about")
    private val currentConfig = AtomicReference(AppConfig())
    private val updateProxyMutex = Mutex()

    data class Endpoint(
        val scheme: String,
        val host: String,
        val port: Int,
        val userInfo: String?,
    ) {
        val ytDlpUrl: String
            get() = buildUrl(includeUserInfo = true)

        val webViewUrl: String
            get() = buildUrl(includeUserInfo = false)

        val javaProxy: Proxy
            get() = Proxy(
                if (scheme.startsWith("socks")) Proxy.Type.SOCKS else Proxy.Type.HTTP,
                InetSocketAddress.createUnresolved(host, port),
            )

        private fun buildUrl(includeUserInfo: Boolean): String {
            val displayHost = if (':' in host && !host.startsWith("[")) "[$host]" else host
            val credentials = userInfo?.takeIf { includeUserInfo }?.let { "$it@" }.orEmpty()
            return "$scheme://$credentials$displayHost:$port"
        }
    }

    fun update(config: AppConfig) {
        currentConfig.set(config)
    }

    fun snapshot(): AppConfig = currentConfig.get()

    fun shouldUseProxy(
        config: AppConfig,
        url: String,
        site: String? = null,
        forceProxy: Boolean = false,
    ): Boolean {
        if (!config.proxyEnabled) return false
        if (forceProxy) return true
        if (isLocalResource(url)) return false
        return !isDomestic(site, url)
    }

    fun ytDlpProxyUrl(
        config: AppConfig,
        url: String,
        site: String? = null,
        forceProxy: Boolean = false,
    ): String? = if (shouldUseProxy(config, url, site, forceProxy)) endpoint(config).ytDlpUrl else null

    /** URLConnection 必须显式传 NO_PROXY，避免更新器临时 JVM 代理污染国内直连请求。 */
    fun javaProxy(config: AppConfig, url: String, site: String? = null): Proxy =
        if (shouldUseProxy(config, url, site)) endpoint(config).javaProxy else Proxy.NO_PROXY

    fun validationError(config: AppConfig): String? {
        if (config.proxyUrl.isBlank()) return "请输入代理地址"
        return runCatching { endpoint(config) }.exceptionOrNull()?.message
    }

    fun endpoint(config: AppConfig): Endpoint {
        val raw = config.proxyUrl.trim()
        require(raw.isNotEmpty()) { "代理已开启，但代理地址为空" }
        val withScheme = if ("://" in raw) raw else "${config.proxyType.lowercase()}://$raw"
        val uri = runCatching { URI(withScheme) }.getOrElse { throw IllegalArgumentException("代理地址格式不正确") }
        val scheme = uri.scheme.orEmpty().lowercase()
        require(scheme in setOf("http", "https", "socks", "socks4", "socks5")) {
            "不支持的代理类型：${uri.scheme.orEmpty()}"
        }
        val host = uri.host.orEmpty()
        require(host.isNotBlank()) { "代理地址缺少主机名" }
        val port = when {
            uri.port in 1..65535 -> uri.port
            uri.port > 65535 -> throw IllegalArgumentException("代理端口必须在 1 到 65535 之间")
            scheme == "https" -> 443
            scheme.startsWith("socks") -> 1080
            else -> 80
        }
        return Endpoint(scheme, host, port, uri.userInfo)
    }

    fun isDomestic(site: String?, url: String): Boolean {
        val normalizedSite = site.orEmpty().trim().lowercase()
        if (normalizedSite in domesticSiteNames) return true
        val host = hostOf(url)
        if (host.isBlank()) return false
        if (host == "localhost" || host == "::1" || host.startsWith("127.")) return true
        if (host.endsWith(".cn")) return true
        return domesticHostSuffixes.any { suffix -> host == suffix || host.endsWith(".$suffix") }
    }

    fun webViewBypassRules(): List<String> =
        domesticHostSuffixes.flatMap { listOf(it, "*.$it") } + listOf("*.cn")

    /** Coil 使用动态 ProxySelector，设置改变后无需重建图片加载器。 */
    fun imageProxySelector(): ProxySelector = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> {
            val target = uri?.toString().orEmpty()
            return try {
                listOf(javaProxy(snapshot(), target))
            } catch (_: IllegalArgumentException) {
                // 配置无效时使用不可达代理，确保不会静默泄漏为直连。
                listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("invalid.proxy", 1)))
            }
        }

        override fun connectFailed(uri: URI?, socketAddress: SocketAddress?, error: IOException?) = Unit
    }

    /**
     * yt-dlp-android 更新器没有代理参数，更新期间临时切换 ProxySelector 并在完成后完整恢复。
     * 避免修改 socksProxyHost / http.proxyHost 等 JVM 全局属性，防止启动期 WebView 预热时
     * Chromium 的 ProxyConfigServiceAndroid 误读到无国内直连白名单的全局代理。
     */
    suspend fun <T> withUpdateProxy(config: AppConfig, block: () -> T): T = updateProxyMutex.withLock {
        if (!config.proxyEnabled) return@withLock block()
        val endpoint = endpoint(config)
        val proxy = endpoint.javaProxy
        val previousSelector = ProxySelector.getDefault()
        val updateSocksVersion = endpoint.scheme == "socks4"
        val previousSocksVersion = if (updateSocksVersion) System.getProperty("socksProxyVersion") else null
        ProxySelector.setDefault(
            object : ProxySelector() {
                override fun select(uri: URI?): List<Proxy> {
                    val scheme = uri?.scheme.orEmpty().lowercase()
                    if (scheme != "http" && scheme != "https") return listOf(Proxy.NO_PROXY)
                    return if (shouldUseProxy(config, uri?.toString().orEmpty())) {
                        listOf(proxy)
                    } else {
                        listOf(Proxy.NO_PROXY)
                    }
                }

                override fun connectFailed(uri: URI?, socketAddress: SocketAddress?, error: IOException?) {
                    previousSelector?.connectFailed(uri, socketAddress, error)
                }
            },
        )
        try {
            if (updateSocksVersion) System.setProperty("socksProxyVersion", "4")
            block()
        } finally {
            ProxySelector.setDefault(previousSelector)
            if (updateSocksVersion) {
                if (previousSocksVersion == null) System.clearProperty("socksProxyVersion")
                else System.setProperty("socksProxyVersion", previousSocksVersion)
            }
        }
    }

    private fun isLocalResource(url: String): Boolean {
        val scheme = runCatching { URI(url).scheme.orEmpty().lowercase() }.getOrDefault("")
        return scheme in localSchemes
    }

    private fun hostOf(url: String): String = runCatching {
        val normalized = if (url.startsWith("www.", true)) "https://$url" else url
        URI(normalized).host.orEmpty().removeSuffix(".").lowercase()
    }.getOrDefault("")
}
