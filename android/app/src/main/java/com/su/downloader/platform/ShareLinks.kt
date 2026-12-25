package com.su.downloader.platform

import java.net.URI

private const val MAX_SHARE_CHARS = 64 * 1024
private const val MAX_URL_CHARS = 8 * 1024
private const val MAX_LINKS = 16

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
        val uri = runCatching { URI(url) }.getOrNull() ?: continue
        val host = uri.host?.lowercase()?.trimEnd('.') ?: continue
        if (uri.rawUserInfo != null || uri.port == 0 || uri.port > 65535) continue
        // Accept DNS names only. Do not resolve an untrusted hostname while opening the sheet.
        if ('.' !in host || !host.substringAfterLast('.').first().isLetter() ||
            localSuffixes.any(host::endsWith)) continue
        // Preserve signed query strings, including '+' and nested percent-encoded URLs.
        val suffix = url.substring(uri.scheme.length + 3 + uri.rawAuthority.length)
        links.add(uri.scheme.lowercase() + "://" + uri.rawAuthority.lowercase() + suffix)
        if (links.size == MAX_LINKS) break
    }
    return links.toList()
}
