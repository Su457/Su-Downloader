package com.su.downloader.platform

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.*
import android.view.View
import com.su.downloader.SuApp
import com.su.downloader.data.CookieStore
import com.su.downloader.engine.DouyinWebResolver
import com.su.downloader.engine.ProxyPolicy
import com.su.downloader.engine.WebViewProxyPolicy
import io.flutter.plugin.common.*
import io.flutter.plugin.platform.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

class LoginViewFactory(private val messenger: BinaryMessenger) : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
    override fun create(context: Context, viewId: Int, args: Any?): PlatformView {
        val options = args as? Map<*, *>
        val site = options?.get("site") as? String ?: "YouTube"
        return LoginPlatformView(context, messenger, viewId, site, options?.get("url") as? String)
    }
}

// 只放开网页对手势缩放的限制，保留原有宽度、初始比例和其他视口设置。
private val ENABLE_PINCH_ZOOM = """
    (() => {
      for (const meta of document.querySelectorAll('meta[name="viewport" i]')) {
        const updated = meta.content
          .replace(/\buser-scalable\s*=\s*(?:no|0)\b/gi, 'user-scalable=yes')
          .replace(/\bmaximum-scale\s*=\s*([\d.]+)/gi,
            (entry, scale) => Number(scale) < 5 ? 'maximum-scale=5' : entry);
        if (updated !== meta.content) meta.content = updated;
      }
    })()
""".trimIndent()

// 抖音桌面版在手机窄屏下会折叠扫码登录区域，统一调整为 1280px 桌面视口并保留双指缩放。
private val ENABLE_DOUYIN_DESKTOP_VIEWPORT = """
    (() => {
      const target = 'width=1280, user-scalable=yes, maximum-scale=5';
      const metas = document.querySelectorAll('meta[name="viewport" i]');
      let changed = false;
      if (metas.length === 0) {
        if (!document.head) return;
        const meta = document.createElement('meta');
        meta.name = 'viewport';
        meta.content = target;
        document.head.appendChild(meta);
        changed = true;
      } else {
        for (const meta of metas) {
          if (meta.content !== target) {
            meta.content = target;
            changed = true;
          }
        }
      }
      if (changed) window.dispatchEvent(new Event('resize'));
    })()
""".trimIndent()

@SuppressLint("SetJavaScriptEnabled")
private class LoginPlatformView(
    context: Context, messenger: BinaryMessenger, id: Int, private val site: String, customUrl: String?,
) : PlatformView, MethodChannel.MethodCallHandler {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val channel = MethodChannel(messenger, "com.su.downloader/login/$id")
    private val web = WebView(context)
    private val domain = CookieStore.SITES[site] ?: android.net.Uri.parse(customUrl.orEmpty()).host
        ?.takeIf { android.net.Uri.parse(customUrl).scheme in setOf("http", "https") } ?: error("站点地址无效")
    private val startUrl = if (!CookieStore.SITES.containsKey(site)) customUrl!! else when (site) {
        "Bilibili" -> "https://passport.bilibili.com/login"
        "抖音" -> "https://www.douyin.com/"
        "小红书" -> "https://www.xiaohongshu.com/explore"
        else -> "https://$domain"
    }
    private var url = startUrl
    private var saving = false
    private var saved = false
    private var error: String? = null
    private var disposed = false
    private var proxyLeaseToken: String? = null
    private val loginSite = site.takeIf { it in CookieStore.SITES }
    private val cookieUrl = if (loginSite != null) "https://$domain" else startUrl

    init {
        channel.setMethodCallHandler(this)
        web.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true
            javaScriptCanOpenWindowsAutomatically = true
            mediaPlaybackRequiresUserGesture = false
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            if (site == "小红书" || site == "抖音") {
                val desktopUa = DouyinWebResolver.desktopUserAgent(runCatching { userAgentString }.getOrNull())
                userAgentString = desktopUa
                DouyinWebResolver.applyDesktopUserAgentMetadata(this, desktopUa)
            }
        }
        CookieManager.getInstance().apply { setAcceptCookie(true); setAcceptThirdPartyCookies(web, true) }
        web.webChromeClient = WebChromeClient()
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.url.scheme !in setOf("http", "https")
            override fun onPageStarted(view: WebView, newUrl: String, favicon: android.graphics.Bitmap?) {
                url = newUrl; error = null; publish()
            }
            override fun onPageCommitVisible(view: WebView, pageUrl: String) {
                if (site != "抖音" || pageUrl == "about:blank") return
                val host = android.net.Uri.parse(pageUrl).host.orEmpty()
                if (host.isNotEmpty()) view.evaluateJavascript(ENABLE_DOUYIN_DESKTOP_VIEWPORT, null)
            }
            override fun onPageFinished(view: WebView, newUrl: String) {
                if (newUrl == "about:blank") {
                    if (view.canGoBack()) view.goBack() else view.loadUrl(startUrl)
                    return
                }
                url = newUrl; publish()
                val host = android.net.Uri.parse(newUrl).host.orEmpty()
                if (host.isNotEmpty()) {
                    view.evaluateJavascript(
                        if (site == "抖音") ENABLE_DOUYIN_DESKTOP_VIEWPORT else ENABLE_PINCH_ZOOM,
                        null,
                    )
                }
            }
            override fun onReceivedError(view: WebView, request: WebResourceRequest, failure: WebResourceError) {
                if (request.isForMainFrame) { error = failure.description.toString(); publish() }
            }
        }
        scope.launch {
            val config = SuApp.configStore.config.first()
            if (disposed) return@launch
            if (ProxyPolicy.shouldUseProxy(config, startUrl, site = loginSite)) {
                val token = WebViewProxyPolicy.acquireProxyLease(config)
                if (disposed) {
                    WebViewProxyPolicy.releaseProxyLease(token)
                    return@launch
                }
                proxyLeaseToken = token
            } else {
                WebViewProxyPolicy.awaitReadyForDirect()
                if (disposed) return@launch
            }
            if (site == "抖音") {
                web.loadUrl(startUrl, mapOf("Accept-Language" to "zh-CN,zh;q=0.9"))
            } else {
                web.loadUrl(startUrl)
            }
        }
        if (loginSite != null) scope.launch {
            while (isActive && !saved) {
                delay(1500)
                if (!saving && !saved && CookieStore.webViewHasUsableAuth(loginSite)) save(manual = false)
            }
        }
    }

    private fun publish() {
        if (!disposed) channel.invokeMethod("state", mapOf("url" to url, "saving" to saving,
            "saved" to saved, "error" to error))
    }
    private suspend fun save(manual: Boolean) {
        if (disposed || saving || saved) return
        saving = true; error = null; publish()
        try {
            val result = CookieStore.saveFromWebView(web.context, cookieUrl)
            saved = result.savedCount > 0 && (loginSite == null || result.hasAuthKey)
            if (!saved && manual) error = "尚未检测到可用的登录凭证，请完成登录后重试"
        } catch (e: Exception) {
            if (manual) error = e.message ?: "保存失败"
        } finally { saving = false; publish() }
    }
    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "ready" -> { publish(); result.success(null) }
            "save" -> { scope.launch { save(manual = true) }; result.success(null) }
            "reload" -> { web.reload(); result.success(null) }
            "back" -> { if (web.canGoBack()) web.goBack(); result.success(web.canGoBack()) }
            else -> result.notImplemented()
        }
    }
    override fun getView(): View = web
    override fun dispose() {
        disposed = true
        proxyLeaseToken?.let(WebViewProxyPolicy::releaseProxyLease)
        proxyLeaseToken = null
        scope.cancel()
        channel.setMethodCallHandler(null)
        web.stopLoading()
        web.destroy()
    }
}
