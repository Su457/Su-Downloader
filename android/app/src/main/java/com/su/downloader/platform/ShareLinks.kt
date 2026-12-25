package com.su.downloader.platform

import com.su.downloader.engine.YdlEngine
import java.net.URI

private const val MAX_SHARE_CHARS = 64 * 1024
private const val MAX_URL_CHARS = 8 * 1024

private val invisible = Regex("[\\u200b-\\u200d\\ufeff]")
private val candidate = Regex(
    """(?i)(?<![a-z0-9_./@=+%-])(?<![a-z]:)""" +
        """(?:https?://|www\.|(?:v\.douyin\.com|xhslink\.(?:com|cn)|b23\.tv|youtu\.be|t\.co|x\.com)(?=/))""" +
        """[^\s\p{Z}<>"'“”‘’【】《》（），。、！；？…]+""",
)
private val localSuffixes = listOf(".localhost", ".local", ".localdomain", ".internal", ".lan", ".home.arpa")

/** External shares require a URL, never the manual parser's fallback to the entire input. */
internal fun extractSharedLinks(text: String): List<String> {
    if (text.length > MAX_SHARE_CHARS) return emptyList()
    val clean = text.replace(invisible, "").replace("&amp;", "&")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
    val links = linkedSetOf<String>()
    for (match in candidate.findAll(clean)) {
        if (match.value.length > MAX_URL_CHARS) continue
        val token = match.value.trimEnd('.', ',', ';', '!', '?', '*')
        val extraClosing = token.count { it == ')' } - token.count { it == '(' }
        val trimmed = if (extraClosing > 0 && token.endsWith(')')) token.dropLast(1) else token
        val url = if (trimmed.startsWith("http", ignoreCase = true)) trimmed else "https://$trimmed"
        links.add(publicHttpUrl(url) ?: continue)
        if (links.size == MAX_BATCH_URLS) break
    }
    return links.toList()
}

internal fun publicHttpUrl(url: String): String? {
    if (url.length > MAX_URL_CHARS) return null
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase() ?: return null
    if (scheme != "http" && scheme != "https") return null
    val host = uri.host?.lowercase()?.trimEnd('.') ?: return null
    if (uri.rawUserInfo != null || uri.port == 0 || uri.port > 65535) return null
    // Accept DNS names only. Do not resolve an untrusted hostname while opening the sheet.
    if ('.' !in host || !host.substringAfterLast('.').first().isLetter() ||
        localSuffixes.any(host::endsWith)) return null
    // Preserve signed query strings, including '+' and nested percent-encoded URLs.
    val suffix = url.substring(scheme.length + 3 + uri.rawAuthority.length)
    return scheme + "://" + uri.rawAuthority.lowercase() + suffix
}

internal fun extractManualLinks(text: String): List<String> {
    if (text.length > MAX_SHARE_CHARS) return emptyList()
    return extractSharedLinks(text).ifEmpty {
        // Do not reinterpret a rejected scheme or credentials as a bare media hostname.
        if ("://" in text || '@' in text) return emptyList()
        listOfNotNull(publicHttpUrl(YdlEngine.extractMediaUrl(text)))
    }
}
