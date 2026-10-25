package com.su.downloader.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.su.downloader.SuApp
import com.su.downloader.data.CookieStore
import com.su.downloader.data.model.AppConfig
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 页面 06 · 内置登录:WebView 完成账号登录,自动抓取 Cookie 存为本机 cookies.txt */
@Composable
fun LoginScreen(onDone: () -> Unit) {
    val config by SuApp.configStore.config.collectAsState(initial = AppConfig())
    // (站点名, 登录起始地址, 登录成功需出现的 Cookie 键)
    var target by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    if (target == null) {
        LoginPicker(autoAcquireDouyinCookie = config.autoAcquireDouyinCookie) { target = it }
    } else {
        LoginWeb(
            target = target!!,
            autoAcquireDouyinCookie = config.autoAcquireDouyinCookie,
            onDone = onDone,
        )
    }
}

/** 各站点"登录成功"的标志 Cookie;为空表示手动保存即可(如抖音的匿名 Cookie) */
private val AUTH_KEYS = mapOf(
    "YouTube" to "SAPISID",
    "Bilibili" to "SESSDATA",
    "X" to "auth_token",
)

private val SITE_DESCRIPTIONS = mapOf(
    "YouTube" to "Google 账号登录 · 支持会员/年龄受限视频",
    "Bilibili" to "扫码或密码登录 · 支持大会员画质,绕过 412 风控",
    "X" to "登录 X 账号 · 解析需要登录的推文视频",
    "抖音" to "自动获取 Cookie；失败时可按页面提示手动操作",
    "小红书" to "电脑端网页登录 · 完成后保存 Cookie，提高受限作品解析成功率",
)

private const val DESKTOP_CHROME_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

@Composable
private fun LoginPicker(
    autoAcquireDouyinCookie: Boolean,
    onChoose: (Triple<String, String, String>) -> Unit,
) {
    var customUrl by remember { mutableStateOf("") }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        Text(
            "登录账号",
            fontSize = 24.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = 14.dp, bottom = 6.dp),
        )
        Text(
            "在内嵌浏览器中打开站点,登录后自动保存 Cookie 到本机,下载该站内容时自动携带(抖音等站点无需登录,打开页面保存即可)。",
            fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 19.sp,
            modifier = Modifier.padding(bottom = 18.dp),
        )

        CookieStore.SITES.forEach { (name, domain) ->
            val description = when {
                name == "抖音" && !autoAcquireDouyinCookie ->
                    "手动模式 · 进入创作服务平台后点「保存并返回」"
                else -> SITE_DESCRIPTIONS[name] ?: domain
            }
            LoginSiteCard(name, description) {
                // B 站直接进登录页,避开"首页 → 点登录 → 跳转"这段最容易白屏的链路
                val startUrl = when (name) {
                    "Bilibili" -> "https://passport.bilibili.com/login"
                    "小红书" -> "https://www.xiaohongshu.com/explore"
                    else -> "https://$domain"
                }
                onChoose(Triple(name, startUrl, AUTH_KEYS[name] ?: ""))
            }
        }

        Text(
            "自定义站点",
            fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            OutlinedTextField(
                value = customUrl,
                onValueChange = { customUrl = it },
                placeholder = { Text("https://example.com", fontSize = 13.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = {
                    val url = customUrl.trim().let { if (it.startsWith("http")) it else "https://$it" }
                    if (url.removePrefix("https://").contains('.')) {
                        onChoose(Triple(hostKeyOf(url), url, ""))
                    }
                },
            ) { Text("登录") }
        }

        PrivacyNote(Modifier.padding(top = 22.dp))
    }
}

private fun hostKeyOf(url: String): String {
    val host = android.net.Uri.parse(url).host ?: "custom"
    return host.removePrefix("www.").substringBefore('.')
}

@Composable
private fun LoginSiteCard(name: String, sub: String, onClick: () -> Unit) {
    GlassCardCompat(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp),
    ) {
        Row(
            Modifier
                .clickable { onClick() }
                .padding(15.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(13.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Language, null, tint = MaterialTheme.colorScheme.primary)
            }
            Column(Modifier.weight(1f).padding(start = 13.dp)) {
                Text(name, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Text(sub, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp))
            }
            Text("前往", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun GlassCardCompat(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    com.su.downloader.ui.components.GlassCard(modifier) { content() }
}

@Composable
private fun PrivacyNote(modifier: Modifier = Modifier) {
    Row(modifier) {
        Icon(
            Icons.Outlined.Shield, null,
            tint = Color(0xFF7EE2AD), modifier = Modifier.padding(top = 2.dp).size(17.dp),
        )
        Text(
            "登录凭证(Cookie)仅保存在本机,只用于下载解析,不会上传到任何服务器;可在登录页随时返回放弃保存。",
            fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 18.sp,
            modifier = Modifier.padding(start = 10.dp),
        )
    }
}

/**
 * 配置登录用 WebView:
 * 1. 默认移动 UA——登录页(X 的 accounts.x.com 等重 JS 页面)对 WebView 兼容性优先;
 *    只有小红书使用桌面 UA 和宽视口，以显示电脑端登录页面;
 * 2. 拦截 bilibili:// 等非 http(s) 深链,避免"网页无法打开";
 * 3. 标准 WebChromeClient(JS 对话框等基础能力);
 * 4. window.open 打开的空白页回退(返回上一页),避免卡白屏;
 * 5. 主文档加载失败回调给 [onError],由界面给出重试入口。
 */
private fun configureLoginWebView(
    view: WebView,
    homeUrl: String,
    desktopMode: Boolean,
    onUrlChanged: (String) -> Unit,
    onError: (String) -> Unit,
    onPageLoaded: (WebView, String) -> Unit,
) {
    view.settings.javaScriptEnabled = true
    view.settings.domStorageEnabled = true
    view.settings.javaScriptCanOpenWindowsAutomatically = true
    view.settings.mediaPlaybackRequiresUserGesture = false
    if (desktopMode) {
        view.settings.userAgentString = DESKTOP_CHROME_USER_AGENT
        view.settings.useWideViewPort = true
        view.settings.loadWithOverviewMode = true
        view.settings.setSupportZoom(true)
        view.settings.builtInZoomControls = true
        view.settings.displayZoomControls = false
    }
    CookieManager.getInstance().setAcceptCookie(true)
    CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)

    view.webChromeClient = object : android.webkit.WebChromeClient() {}

    view.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(v: WebView, request: android.webkit.WebResourceRequest): Boolean {
            val scheme = request.url.scheme
            return scheme != "http" && scheme != "https"
        }

        override fun onPageFinished(v: WebView, url: String) {
            when {
                // window.open 弹出的空白页:回退而不是卡住
                url == "about:blank" -> if (v.canGoBack()) v.goBack() else v.loadUrl(homeUrl)
                url.startsWith("http") -> {
                    onUrlChanged(url)
                    onPageLoaded(v, url)
                }
            }
        }

        override fun onReceivedError(
            v: WebView,
            request: android.webkit.WebResourceRequest,
            error: android.webkit.WebResourceError,
        ) {
            if (request.isForMainFrame) {
                onError(error.description?.toString()?.ifBlank { "页面加载失败" } ?: "页面加载失败")
            }
        }
    }
}

/**
 * 从已经完整加载的抖音首页内部发起普通链接跳转，保留首页初始化、浏览上下文和来源页。
 * 这不同于把 creator.douyin.com 直接作为起始页，也不依赖抖音随时可能调整的菜单 DOM。
 */
private fun startDouyinCookieNavigation(view: WebView, onFailure: () -> Unit) {
    val script = """
        (() => {
          if (!document.body) return 'not-ready';
          const link = document.createElement('a');
          link.href = 'https://creator.douyin.com/';
          link.style.display = 'none';
          document.body.appendChild(link);
          link.click();
          return 'started';
        })()
    """.trimIndent()
    view.postDelayed(
        {
            view.evaluateJavascript(script) { result ->
                if (result != "\"started\"") onFailure()
            }
        },
        1200L,
    )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun LoginWeb(
    target: Triple<String, String, String>,
    autoAcquireDouyinCookie: Boolean,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var currentUrl by remember { mutableStateOf(target.second) }
    var saved by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var douyinAutoStarted by remember { mutableStateOf(false) }
    var douyinAutoFailed by remember { mutableStateOf(false) }
    var douyinSaveScheduled by remember { mutableStateOf(false) }
    val webViewRef = remember { mutableStateOf<WebView?>(null) }
    val authKey = target.third.ifBlank { null }

    // Cookie 始终从站点自身域名收(登录起始页可能是 passport/accounts 等子域)
    val cookieUrl = CookieStore.SITES[target.first]?.let { "https://$it" } ?: target.second

    fun trySave(manual: Boolean, reportAutoFailure: Boolean = false) {
        if (saving || saved) return
        saving = true
        scope.launch {
            try {
                val result = CookieStore.saveFromWebView(context, cookieUrl, authKey)
                val credentialsReady = result.savedCount > 0 && (authKey == null || result.hasAuthKey) &&
                    (target.first != "X" || CookieStore.hasUsableXAuth(context))
                if (credentialsReady) {
                    saved = true
                    douyinAutoFailed = false
                    kotlinx.coroutines.delay(1100)
                    onDone()
                } else if (manual) {
                    android.widget.Toast.makeText(
                        context,
                        "未检测到 ${target.first} 的登录凭证,请完成登录后再保存",
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                } else if (reportAutoFailure) {
                    douyinAutoFailed = true
                }
            } finally {
                saving = false
            }
        }
    }

    // 自动流程包含网页动态加载和跳转；超时后保留页面并给出手动兜底步骤。
    LaunchedEffect(target, douyinAutoStarted) {
        if (autoAcquireDouyinCookie && target.first == "抖音" && douyinAutoStarted) {
            kotlinx.coroutines.delay(15_000)
            if (!saved) douyinAutoFailed = true
        }
    }

    // 轮询检测登录成功:进入立即查一次(已是登录态则直接保存返回),之后每 1.5 秒复查
    LaunchedEffect(target) {
        while (isActive && !saved) {
            if (authKey != null) {
                val credentialsVisible = when (target.first) {
                    "YouTube" -> CookieStore.webViewHasUsableYouTubeAuth(cookieUrl)
                    "X" -> CookieStore.webViewHasCookie(cookieUrl, "auth_token") &&
                        CookieStore.webViewHasCookie(cookieUrl, "ct0")
                    else -> CookieStore.webViewHasCookie(cookieUrl, authKey)
                }
                if (credentialsVisible) {
                    trySave(manual = false)
                }
            }
            kotlinx.coroutines.delay(1500)
        }
    }

    Column(Modifier.fillMaxSize()) {
        // 顶栏
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 12.dp, end = 18.dp, top = 12.dp, bottom = 8.dp),
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
                    .clickable { onDone() },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, tint = MaterialTheme.colorScheme.onSurface) }
            Text(
                "登录 ${target.first}",
                fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(start = 12.dp),
            )
            Box(Modifier.weight(1f))
            Button(onClick = { trySave(manual = true) }) { Text("保存并返回") }
        }

        // 地址条
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
                .padding(horizontal = 13.dp, vertical = 9.dp),
        ) {
            Icon(Icons.Outlined.Lock, null, tint = Color(0xFF7EE2AD), modifier = Modifier.size(13.dp))
            Text(
                android.net.Uri.parse(currentUrl).host ?: currentUrl,
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Box(Modifier.weight(1f))
            Text(
                if (target.first == "小红书") "电脑端模式" else "内嵌浏览器",
                fontSize = 10.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Box(Modifier.weight(1f)) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        configureLoginWebView(
                            this,
                            target.second,
                            desktopMode = target.first == "小红书",
                            onUrlChanged = { url -> currentUrl = url },
                            onError = { loadError = it },
                            onPageLoaded = { loadedView, url ->
                                if (target.first != "抖音" || !autoAcquireDouyinCookie) {
                                    return@configureLoginWebView
                                }
                                val host = runCatching { android.net.Uri.parse(url).host.orEmpty() }.getOrDefault("")
                                if (host == "creator.douyin.com" || host.endsWith(".creator.douyin.com")) {
                                    if (!douyinSaveScheduled) {
                                        douyinSaveScheduled = true
                                        scope.launch {
                                            kotlinx.coroutines.delay(1200)
                                            trySave(manual = false, reportAutoFailure = true)
                                        }
                                    }
                                } else if (!douyinAutoStarted &&
                                    (host == "douyin.com" || host.endsWith(".douyin.com"))
                                ) {
                                    douyinAutoStarted = true
                                    startDouyinCookieNavigation(loadedView) { douyinAutoFailed = true }
                                }
                            },
                        )
                        webViewRef.value = this
                    }.also { it.loadUrl(target.second) }
                },
                modifier = Modifier.fillMaxSize(),
            )
            // 页面加载失败横幅:给一个明确的重试入口,不再无声白屏
            loadError?.let { error ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xE6170B12))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Text(
                        "页面加载失败:$error",
                        fontSize = 11.5.sp, color = Color(0xFFFFB4BC), lineHeight = 16.sp,
                    )
                    Text(
                        "点此重试(多次失败可稍后再试,或改用电脑导出 cookies.txt)",
                        fontSize = 11.sp,
                        color = Color(0xFFBAF3D4),
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .padding(top = 6.dp)
                            .clickable {
                                loadError = null
                                webViewRef.value?.reload()
                            }
                            .padding(vertical = 2.dp),
                    )
                }
            }
            if (saved) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color(0xCC0A0F1E)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Outlined.CheckCircle, null, tint = Color(0xFF7EE2AD), modifier = Modifier.size(52.dp))
                        Text(
                            "登录成功 · Cookie 已自动保存",
                            color = Color(0xFFBAF3D4), fontSize = 14.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 14.dp),
                        )
                    }
                }
            }
        }

        if (douyinAutoFailed && !saved) {
            Text(
                "自动获取 Cookie 失败，请手动点击右上角菜单 → 创作服务平台，页面跳转后点击「保存并返回」。",
                fontSize = 11.5.sp,
                color = Color(0xFFFFB4BC),
                lineHeight = 17.sp,
                modifier = Modifier
                    .padding(horizontal = 20.dp, vertical = 6.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0x33FF6E7D))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            )
        }

        PrivacyNote(Modifier.padding(horizontal = 20.dp, vertical = 10.dp))
    }
}
