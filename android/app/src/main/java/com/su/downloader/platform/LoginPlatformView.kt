package com.su.downloader.platform

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.*
import android.view.View
import com.su.downloader.SuApp
import com.su.downloader.data.CookieStore
import io.flutter.plugin.common.*
import io.flutter.plugin.platform.*
import kotlinx.coroutines.*

class LoginViewFactory(private val messenger: BinaryMessenger) : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
    override fun create(context: Context, viewId: Int, args: Any?): PlatformView {
        val site = (args as? Map<*, *>)?.get("site") as? String ?: "YouTube"
        return LoginPlatformView(context, messenger, viewId, site, (args as? Map<*, *>)?.get("url") as? String)
    }
}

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
        "小红书" -> "https://www.xiaohongshu.com/explore"
        else -> "https://$domain"
    }
    private var url = startUrl
    private var saving = false
    private var saved = false
    private var error: String? = null
    private var autoFailed = false
    private var douyinStarted = false
    private var creatorSaveStarted = false
    private var disposed = false
    private val authKey get() = when (site) { "YouTube" -> "SAPISID"; "Bilibili" -> "SESSDATA"; "X" -> "auth_token"; else -> "" }
    private val cookieUrl get() = if (site == "X") "https://x.com" else if (CookieStore.SITES.containsKey(site)) "https://$domain" else startUrl

    init {
        channel.setMethodCallHandler(this)
        web.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true
            javaScriptCanOpenWindowsAutomatically = true
            mediaPlaybackRequiresUserGesture = false
            if (site == "小红书") {
                userAgentString = SuApp.DESKTOP_UA
                useWideViewPort = true; loadWithOverviewMode = true
                builtInZoomControls = true; displayZoomControls = false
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
            override fun onPageFinished(view: WebView, newUrl: String) {
                if (newUrl == "about:blank") {
                    if (view.canGoBack()) view.goBack() else view.loadUrl(startUrl)
                    return
                }
                url = newUrl; publish()
                val host = android.net.Uri.parse(newUrl).host.orEmpty()
                if (site == "抖音" && SuApp.queueManager.config.autoAcquireDouyinCookie) {
                    if (host == "creator.douyin.com" && !creatorSaveStarted) {
                        creatorSaveStarted = true
                        scope.launch { delay(1200); save(manual = false, reportFailure = true) }
                    } else if ((host == "douyin.com" || host.endsWith(".douyin.com")) && !douyinStarted) {
                        douyinStarted = true
                        scope.launch {
                            delay(1200)
                            if (!disposed) web.evaluateJavascript("""
                                (() => {
                                  if (!document.body) return 'not-ready';
                                  const link = document.createElement('a');
                                  link.href = 'https://creator.douyin.com/';
                                  link.style.display = 'none';
                                  document.body.appendChild(link);
                                  link.click(); return 'started';
                                })()
                            """.trimIndent()) { result ->
                                if (result != "\"started\"") { autoFailed = true; publish() }
                            }
                        }
                        scope.launch { delay(15000); if (!saved) { autoFailed = true; publish() } }
                    }
                }
            }
            override fun onReceivedError(view: WebView, request: WebResourceRequest, failure: WebResourceError) {
                if (request.isForMainFrame) { error = failure.description.toString(); publish() }
            }
        }
        web.loadUrl(startUrl)
        scope.launch {
            while (isActive) {
                delay(1500)
                val usable = when (site) {
                    "YouTube" -> CookieStore.webViewHasUsableYouTubeAuth(cookieUrl)
                    "X" -> CookieStore.webViewHasCookie(cookieUrl, "auth_token") && CookieStore.webViewHasCookie(cookieUrl, "ct0")
                    else -> authKey.isNotBlank() && CookieStore.webViewHasCookie(cookieUrl, authKey)
                }
                if (usable && !saved && !saving) save(manual = false)
            }
        }
    }
    private fun publish() {
        if (!disposed) channel.invokeMethod("state", mapOf("url" to url, "saving" to saving,
            "saved" to saved, "error" to error, "autoFailed" to autoFailed))
    }
    private suspend fun save(manual: Boolean, reportFailure: Boolean = false) {
        if (saving || saved) return
        saving = true; error = null; publish()
        try {
            CookieManager.getInstance().flush()
            val result = CookieStore.saveFromWebView(web.context, cookieUrl, authKey.ifBlank { null })
            val usable = when (site) {
                "X" -> CookieStore.hasUsableXAuth(web.context)
                "YouTube" -> CookieStore.hasUsableYouTubeAuth(web.context)
                else -> authKey.isBlank() || result.hasAuthKey
            }
            saved = result.savedCount > 0 && usable
            if (!saved && (manual || reportFailure)) error = "尚未检测到可用的登录凭证，请完成登录后重试"
        } catch (e: Exception) {
            if (manual || reportFailure) error = e.message ?: "保存失败"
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
        disposed = true; scope.cancel(); channel.setMethodCallHandler(null)
        web.stopLoading(); web.destroy()
    }
}
