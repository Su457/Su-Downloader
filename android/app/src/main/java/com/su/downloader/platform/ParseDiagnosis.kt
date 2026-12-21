package com.su.downloader.platform

import com.su.downloader.data.CookieStore
import com.su.downloader.engine.YdlEngine
import java.net.URI

internal fun webHost(url: String): String? = runCatching {
    val uri = URI(url)
    uri.host?.lowercase()?.trimEnd('.')?.takeIf {
        it.isNotBlank() && uri.scheme?.lowercase() in setOf("http", "https") && uri.rawUserInfo == null
    }
}.getOrNull()

private fun loginSite(host: String): String? = when (host.removePrefix("www.")) {
    "youtu.be" -> "YouTube"
    "b23.tv" -> "Bilibili"
    "xhslink.com", "xhslink.cn" -> "小红书"
    else -> CookieStore.builtInSite(host)
}

/** 仅用于提示，保留原始错误详情，不改变引擎重试、匿名回退或入队行为。 */
internal fun diagnoseParseFailure(url: String, message: String): Map<String, Any?> {
    val host = webHost(url)
    val text = message.lowercase()
    fun has(vararg patterns: String) = patterns.any(text::contains)
    val kind = when {
        has("proxyerror", "proxy error", "connect to proxy", "proxy connection", "proxy authentication",
            "tunnel connection failed", "socks error", "代理连接", "代理服务器", "http error 407") -> "proxy"
        has("no space left", "enospc", "空间不足") -> "space"
        has("permission denied", "eacces", "read-only file system", "存储权限", "无法写入") -> "storage"
        has("too many requests", "http error 429", "http 429", "请求过于频繁") -> "rateLimit"
        has("cookies have expired", "cookies are no longer valid", "invalid cookies", "fresh cookies",
            "cookie expired", "cookie 已过期", "cookie已过期", "cookie 失效", "cookie失效",
            "登录已过期", "登录失效", "登录状态已失效", "凭证已过期", "凭证已失效") -> "expired"
        has("members-only", "member-only", "private video", "video is private", "仅会员", "私密作品") -> "restricted"
        has("video has been removed", "has been deleted", "http error 404", "http 404", "已删除", "已下架") -> "removed"
        has("timed out", "timeout", "解析超时", "网络超时", "unknownhostexception", "unable to resolve host",
            "name or service not known", "connection refused", "failed to connect", "网络连接失败",
            "getaddrinfo failed", "network is unreachable", "网络不可用", "网络异常") ||
            YdlEngine.looksLikeTransientNetworkError(text) -> "network"
        YdlEngine.looksLikeAuthError(text) || has("http error 401", "http 401", "需要登录", "请先登录",
            "请登录", "未登录", "重新登录", "登录后", "login is required") -> "login"
        has("http error 403", "http 403", "forbidden", "访问被拒绝") -> "forbidden"
        has("unsupported url", "not a valid url", "无效的链接", "不支持的链接") -> "unsupported"
        has("unable to extract", "failed to extract", "extractor error", "signature extraction failed",
            "please update yt-dlp", "解析器没有返回有效") -> "engine"
        else -> "unknown"
    }
    return mapOf("kind" to kind, "site" to host?.let(::loginSite), "canOpen" to (host != null))
}
