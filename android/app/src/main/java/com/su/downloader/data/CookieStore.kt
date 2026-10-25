package com.su.downloader.data

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import android.webkit.CookieManager
import androidx.webkit.CookieManagerCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * WebView 内置登录的 Cookie 存取。
 * 全部站点共用一个 Netscape cookies.txt(与浏览器导出格式一致,yt-dlp 按域名自动匹配);
 * 每次保存只替换目标站点自己的条目,其他站点的 Cookie 保留。
 */
object CookieStore {

    private val fileLock = Any()

    /** 内置登录支持的站点:显示名 → 站点域名 */
    val SITES = linkedMapOf(
        "YouTube" to "youtube.com",
        "Bilibili" to "bilibili.com",
        "X" to "x.com",
        "抖音" to "douyin.com",
        "小红书" to "xiaohongshu.com",
    )

    /** X 迁移后仍可能保留 twitter.com 域 Cookie，两个根域需成组保存/清理。 */
    private val DOMAIN_GROUPS = mapOf(
        "x.com" to listOf("x.com", "twitter.com"),
        "twitter.com" to listOf("x.com", "twitter.com"),
    )

    private data class AuthRule(
        val requestHost: String,
        /** 每组至少命中一个；不同组之间必须同时满足。 */
        val requiredGroups: List<Set<String>>,
    )

    /** 与各 yt-dlp 提取器的登录判定一致，避免只检查单个 Cookie 造成误报。 */
    private val REQUIRED_SITE_AUTH = mapOf(
        "YouTube" to AuthRule(
            "www.youtube.com",
            listOf(
                setOf("LOGIN_INFO"),
                setOf("SAPISID", "__Secure-1PAPISID", "__Secure-3PAPISID"),
            ),
        ),
        "Bilibili" to AuthRule("www.bilibili.com", listOf(setOf("SESSDATA"))),
        "X" to AuthRule("api.x.com", listOf(setOf("auth_token"), setOf("ct0"))),
    )

    private const val HTTP_ONLY_PREFIX = "#HttpOnly_"

    data class CookieSaveResult(val savedCount: Int, val hasAuthKey: Boolean)

    fun cookiesDir(context: Context): File = File(context.filesDir, "cookies").apply { mkdirs() }

    /** 所有站点共用的 Cookie 文件 */
    fun cookieFile(context: Context): File = File(cookiesDir(context), "cookies.txt")

    private fun isCookieLine(line: String): Boolean =
        line.isNotBlank() && (!line.startsWith("#") || line.startsWith(HTTP_ONLY_PREFIX)) &&
            line.split('\t').size == 7

    /** 行 → 域名(去掉 HttpOnly 标记与前导点);普通注释行返回 null */
    private fun lineDomain(line: String): String? {
        if (!isCookieLine(line)) return null
        val d = line.substringBefore('\t').removePrefix(HTTP_ONLY_PREFIX)
            .removePrefix(".").trim().lowercase()
        return d.ifBlank { null }
    }

    private fun lineName(line: String): String? =
        line.split('\t').getOrNull(5)?.trim()?.ifBlank { null }

    private fun lineValue(line: String): String? =
        line.split('\t').getOrNull(6)?.trim()?.ifBlank { null }

    private fun readLinesOrThrow(file: File): List<String> {
        val backup = File(file.path + ".bak")
        if (!file.exists() && !backup.exists()) return emptyList()
        return if (backup.exists()) {
            AtomicFile(file).openRead().bufferedReader(Charsets.UTF_8).use { it.readLines() }
        } else {
            file.readLines(Charsets.UTF_8)
        }
    }

    private fun readLines(file: File): List<String> =
        runCatching { readLinesOrThrow(file) }.getOrDefault(emptyList())

    private fun writeAtomically(file: File, text: String) {
        val atomic = AtomicFile(file)
        var output: java.io.FileOutputStream? = null
        try {
            output = atomic.startWrite()
            output.write(text.toByteArray(Charsets.UTF_8))
            atomic.finishWrite(output)
        } catch (error: Throwable) {
            atomic.failWrite(output)
            throw error
        }
    }

    /** 根域、父域和子域都视为同一站点；裸 TLD 永远不参与匹配。 */
    private fun sameSite(lineDomain: String, host: String): Boolean {
        val domain = lineDomain.removePrefix(".").lowercase()
        val normalizedHost = host.removePrefix("www.").lowercase()
        if (!domain.contains('.') || !normalizedHost.contains('.')) return false
        return domain == normalizedHost || domain.endsWith(".$normalizedHost") ||
            normalizedHost.endsWith(".$domain")
    }

    private fun relatedDomains(host: String): List<String> {
        val canonical = host.removePrefix("www.").lowercase()
        return DOMAIN_GROUPS[canonical] ?: listOf(canonical)
    }

    /** Netscape Cookie 的标准 domain-match；用于确认 Cookie 真能发送给 api.x.com。 */
    internal fun domainMatchesHost(cookieDomain: String, requestHost: String): Boolean {
        val domain = cookieDomain.removePrefix(".").lowercase()
        val host = requestHost.lowercase()
        return domain.contains('.') && (host == domain || host.endsWith(".$domain"))
    }

    internal fun normalizedLegacyLine(line: String): String {
        if (!isCookieLine(line)) return line
        val parts = line.split('\t').toMutableList()
        val httpOnly = parts[0].startsWith(HTTP_ONLY_PREFIX)
        val domain = lineDomain(line)
        val canonical = when (domain) {
            "www.x.com" -> "x.com"
            "www.twitter.com" -> "twitter.com"
            else -> return line
        }
        parts[0] = (if (httpOnly) HTTP_ONLY_PREFIX else "") + ".$canonical"
        parts[1] = "TRUE"
        return parts.joinToString("\t")
    }

    private fun cookieNameValuePairs(raw: String): List<Pair<String, String>> =
        raw.split(';').mapNotNull { entry ->
            val index = entry.indexOf('=')
            if (index <= 0) null else {
                val name = entry.substring(0, index).trim()
                val value = entry.substring(index + 1).trim()
                if (name.isBlank() || value.isBlank()) null else name to value
            }
        }

    private data class ExportCookie(
        val name: String,
        val value: String,
        val domain: String,
        val path: String,
        val includeSubdomains: Boolean,
        val secure: Boolean,
        val httpOnly: Boolean,
        val expiresAt: Long,
    ) {
        fun netscapeLine(): String {
            val normalizedDomain = domain.removePrefix(".").lowercase()
            val domainField = (if (httpOnly) HTTP_ONLY_PREFIX else "") +
                (if (includeSubdomains) ".$normalizedDomain" else normalizedDomain)
            return listOf(
                domainField,
                if (includeSubdomains) "TRUE" else "FALSE",
                path.ifBlank { "/" },
                if (secure) "TRUE" else "FALSE",
                expiresAt.coerceAtLeast(0L).toString(),
                name,
                value,
            ).joinToString("\t")
        }
    }

    internal fun parseSetCookieForExport(
        raw: String,
        requestHost: String,
        nowSeconds: Long = System.currentTimeMillis() / 1000,
    ): String? {
        val parts = raw.split(';').map(String::trim)
        val nameValue = parts.firstOrNull().orEmpty()
        val separator = nameValue.indexOf('=')
        if (separator <= 0) return null
        val name = nameValue.substring(0, separator).trim()
        val value = nameValue.substring(separator + 1).trim()
        if (name.isBlank() || value.isBlank()) return null

        val attributes = linkedMapOf<String, String>()
        val flags = hashSetOf<String>()
        parts.drop(1).forEach { attribute ->
            val index = attribute.indexOf('=')
            if (index > 0) {
                attributes[attribute.substring(0, index).trim().lowercase()] =
                    attribute.substring(index + 1).trim()
            } else if (attribute.isNotBlank()) {
                flags += attribute.lowercase()
            }
        }
        val domainAttribute = attributes["domain"]?.trim().orEmpty()
        val includeSubdomains = domainAttribute.isNotBlank()
        val domain = domainAttribute.removePrefix(".").ifBlank { requestHost }.lowercase()
        if (!domainMatchesHost(domain, requestHost)) return null
        val maxAge = attributes["max-age"]?.toLongOrNull()
        val expiresAt = when {
            maxAge != null -> (nowSeconds + maxAge).coerceAtLeast(0L)
            attributes["expires"] != null -> parseCookieExpiry(attributes.getValue("expires"))
            else -> 0L
        }
        return ExportCookie(
            name = name,
            value = value,
            domain = domain,
            path = attributes["path"].orEmpty().ifBlank { "/" },
            includeSubdomains = includeSubdomains,
            secure = "secure" in flags,
            httpOnly = "httponly" in flags,
            expiresAt = expiresAt,
        ).netscapeLine()
    }

    private fun parseCookieExpiry(raw: String): Long {
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, dd-MMM-yyyy HH:mm:ss zzz",
            "EEE MMM dd HH:mm:ss yyyy",
        )
        return patterns.firstNotNullOfOrNull { pattern ->
            runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    isLenient = true
                    timeZone = TimeZone.getTimeZone("GMT")
                }.parse(raw)?.time?.div(1000L)
            }.getOrNull()
        } ?: 0L
    }

    /** Netscape 允许 expiry 为空表示会话 Cookie；非空非数字才是损坏记录。 */
    private fun isUnexpired(expiryText: String, nowSeconds: Long = System.currentTimeMillis() / 1000): Boolean {
        val raw = expiryText.trim()
        if (raw.isBlank() || raw == "0") return true
        return raw.toLongOrNull()?.let { it > nowSeconds } == true
    }

    /**
     * 迁移旧版"按站点分文件"的数据到共享 cookies.txt,然后删除旧文件。
     * 幂等,可安全地每次启动调用。
     */
    fun migrateLegacy(context: Context) {
        synchronized(fileLock) {
            val dir = cookiesDir(context)
            val target = cookieFile(context)
            data class Candidate(val line: String, val canonical: Boolean, val expiryRank: Long)
            val selected = linkedMapOf<String, Candidate>()

            fun addLine(source: String): Boolean {
                val line = normalizedLegacyLine(source)
                if (!isCookieLine(line) || lineValue(line) == null) return false
                val parts = line.split('\t')
                if (!isUnexpired(parts[4])) return false
                val key = lineDomain(line) + "|" + parts[2] + "|" + parts[5]
                val candidate = Candidate(
                    line = line,
                    canonical = normalizedLegacyLine(source) == source,
                    expiryRank = parts[4].trim().toLongOrNull() ?: 0L,
                )
                val previous = selected[key]
                if (previous == null ||
                    (!previous.canonical && candidate.canonical) ||
                    previous.canonical == candidate.canonical && candidate.expiryRank >= previous.expiryRank
                ) {
                    selected[key] = candidate
                }
                return true
            }

            val targetExists = target.exists() || File(target.path + ".bak").exists()
            val targetLines = if (targetExists) {
                runCatching { readLinesOrThrow(target) }.getOrElse { return@synchronized }
            } else emptyList()
            targetLines.filter(::isCookieLine).forEach(::addLine)
            val legacyFiles = dir.listFiles { f ->
                f.name.endsWith(".cookies.txt") && f.name != "cookies.txt"
            }.orEmpty()
            val successfullyMerged = mutableListOf<File>()
            legacyFiles.forEach { legacy ->
                val lines = runCatching { legacy.readLines() }.getOrNull() ?: return@forEach
                var hadValidLine = false
                lines.filter(::isCookieLine).forEach { hadValidLine = addLine(it) || hadValidLine }
                if (hadValidLine) successfullyMerged += legacy
            }
            val merged = selected.values.map { it.line }
            if (merged.isNotEmpty()) {
                writeAtomically(
                    target,
                    (listOf("# Netscape HTTP Cookie File") + merged).joinToString("\n", postfix = "\n"),
                )
                // 只有共享文件安全落盘后才消费旧文件，避免迁移中断导致登录信息丢失。
                successfullyMerged.forEach { it.delete() }
            }
        }
    }

    /** 已保存登录的站点(域名 → 显示名) */
    fun savedSites(context: Context): List<String> {
        val file = cookieFile(context)
        if (!file.exists() && !File(file.path + ".bak").exists()) return emptyList()
        val domains = synchronized(fileLock) { readLines(file) }
            .mapNotNull { lineDomain(it) }
            .filter { it.contains('.') }  // 过滤爬域爬到的裸 TLD(com 等)
            .distinct()
        return buildList {
            fun hasRequiredAuth(site: String): Boolean {
                val rule = REQUIRED_SITE_AUTH[site] ?: return true
                return hasUsableAuth(file, rule)
            }

            if (domains.any { it == "x.com" || it.endsWith(".x.com") || it == "twitter.com" || it.endsWith(".twitter.com") } &&
                hasRequiredAuth("X")
            ) add("X")
            domains.forEach { domain ->
                if (domain == "x.com" || domain.endsWith(".x.com") ||
                    domain == "twitter.com" || domain.endsWith(".twitter.com")
                ) return@forEach
                val site = SITES.entries.firstOrNull { domain == it.value || domain.endsWith(".${it.value}") }?.key
                if (site == null) add(domain) else if (hasRequiredAuth(site)) add(site)
            }
        }.distinct()
    }

    fun hasUsableXAuth(context: Context): Boolean =
        hasUsableAuth(cookieFile(context), checkNotNull(REQUIRED_SITE_AUTH["X"]))

    fun hasUsableYouTubeAuth(context: Context): Boolean =
        hasUsableYouTubeAuth(cookieFile(context))

    internal fun hasUsableYouTubeAuth(file: File): Boolean =
        hasUsableAuth(file, checkNotNull(REQUIRED_SITE_AUTH["YouTube"]))

    private fun hasUsableAuth(file: File, rule: AuthRule): Boolean =
        rule.requiredGroups.all { alternatives ->
            alternatives.any { name -> hasUsableCookie(file, rule.requestHost, name) }
        }

    internal fun hasUsableCookie(file: File, requestHost: String, requiredName: String): Boolean {
        val nowSeconds = System.currentTimeMillis() / 1000
        return synchronized(fileLock) { readLines(file) }.any { line ->
            if (!isCookieLine(line)) return@any false
            val parts = line.split('\t')
            isUnexpired(parts[4], nowSeconds) && parts[5] == requiredName && parts[6].isNotBlank() &&
                lineDomain(line)?.let { domainMatchesHost(it, requestHost) } == true
        }
    }

    /** 清除 Cookie;[site] 为站点显示名或域名,null 表示全部清除 */
    fun clear(context: Context, site: String? = null, onComplete: (() -> Unit)? = null) {
        val file = cookieFile(context)
        synchronized(fileLock) {
            if (site == null) {
                AtomicFile(file).delete()
                // “清除登录凭证”同时退出内置浏览器，避免旧 WebView Cookie 被自动重新导出。
                CookieManager.getInstance().removeAllCookies {
                    CookieManager.getInstance().flush()
                    onComplete?.invoke()
                }
                return
            }
            val domains = relatedDomains(SITES[site] ?: site.lowercase())
            val existing = runCatching { readLinesOrThrow(file) }.getOrElse { return }
            val kept = existing
                .filter { lineDomain(it)?.let { d -> domains.none { host -> sameSite(d, host) } } != false }
            if (kept.none(::isCookieLine)) AtomicFile(file).delete()
            else writeAtomically(file, kept.joinToString("\n", postfix = "\n"))
            onComplete?.invoke()
        }
    }

    private fun webViewCookieNames(siteUrl: String): Set<String> {
        val host = Uri.parse(siteUrl).host?.removePrefix("www.") ?: return emptySet()
        val manager = CookieManager.getInstance()
        return buildSet {
            relatedDomains(host).forEach { domain ->
                listOf(domain, "www.$domain").forEach { queryHost ->
                    listOf("https", "http").forEach { scheme ->
                        manager.getCookie("$scheme://$queryHost")
                            ?.let(::cookieNameValuePairs)?.forEach { add(it.first) }
                    }
                }
            }
        }
    }

    fun webViewHasCookie(siteUrl: String, requiredName: String): Boolean =
        requiredName in webViewCookieNames(siteUrl)

    fun webViewHasUsableYouTubeAuth(siteUrl: String): Boolean {
        val names = webViewCookieNames(siteUrl)
        val rule = checkNotNull(REQUIRED_SITE_AUTH["YouTube"])
        return rule.requiredGroups.all { group -> group.any(names::contains) }
    }

    /** 每个 yt-dlp 进程只拿独立副本，防止其退出时并发重写共享 cookies.txt。 */
    fun createYtdlpSnapshot(source: File?, directory: File, prefix: String): File? = synchronized(fileLock) {
        if (source == null) return@synchronized null
        val lines = readLinesOrThrow(source).filter(::isCookieLine)
        if (lines.isEmpty()) {
            throw IllegalStateException("Cookie 文件中没有有效凭证，请重新登录后再试")
        }
        directory.mkdirs()
        val snapshot = File.createTempFile("su-$prefix-", ".cookies.txt", directory)
        try {
            snapshot.writeText((listOf("# Netscape HTTP Cookie File") + lines).joinToString("\n", postfix = "\n"))
            snapshot
        } catch (error: Throwable) {
            snapshot.delete()
            throw error
        }
    }

    /**
     * 从 WebView 抓取 [siteUrl] 对应的规范根域 Cookie，合并进共享 cookies.txt。
     * X 同时检查 x.com/twitter.com，但不会再把父域 Cookie 错写成 .www.x.com。
     *
     * @param requiredKey 登录成功才有的 Cookie 键(如 SAPISID/SESSDATA);
     *        新抓取缺关键键而共享文件里该站点已有 → 保留旧条目不覆盖
     */
    suspend fun saveFromWebView(
        context: Context,
        siteUrl: String,
        requiredKey: String? = null,
    ): CookieSaveResult = withContext(Dispatchers.IO) {
        val manager = CookieManager.getInstance()
        manager.flush()
        val host = Uri.parse(siteUrl).host?.removePrefix("www.")
            ?: return@withContext CookieSaveResult(0, false)
        val domains = relatedDomains(host)

        // 先查规范根域；www 查询仅补充遗漏项，写入时仍归到正确根域。
        val cookies = LinkedHashMap<String, ExportCookie>()
        val canReadAttributes = WebViewFeature.isFeatureSupported(WebViewFeature.GET_COOKIE_INFO)
        domains.forEach { domain ->
            listOf(domain, "www.$domain").forEach { queryHost ->
                listOf("https", "http").forEach { scheme ->
                    val queryUrl = "$scheme://$queryHost/"
                    if (canReadAttributes) {
                        CookieManagerCompat.getCookieInfo(manager, queryUrl).forEach { raw ->
                            val line = parseSetCookieForExport(raw, queryHost) ?: return@forEach
                            val fields = line.split('\t')
                            val cookieDomain = fields[0].removePrefix(HTTP_ONLY_PREFIX).removePrefix(".")
                            val cookie = ExportCookie(
                                name = fields[5],
                                value = fields[6],
                                domain = cookieDomain,
                                path = fields[2],
                                includeSubdomains = fields[1] == "TRUE",
                                secure = fields[3] == "TRUE",
                                httpOnly = fields[0].startsWith(HTTP_ONLY_PREFIX),
                                expiresAt = fields[4].toLongOrNull() ?: 0L,
                            )
                            cookies["$cookieDomain|${cookie.path}|${cookie.name}"] = cookie
                        }
                    } else {
                        manager.getCookie(queryUrl)?.let(::cookieNameValuePairs)?.forEach { (name, value) ->
                            val cookie = ExportCookie(
                                name = name,
                                value = value,
                                domain = domain,
                                path = "/",
                                includeSubdomains = true,
                                secure = scheme == "https",
                                httpOnly = false,
                                expiresAt = 0L,
                            )
                            cookies.putIfAbsent("$domain|/|$name", cookie)
                        }
                    }
                }
            }
        }

        val authRequestHost = if (host == "x.com" || host == "twitter.com") "api.x.com" else host
        val requiredGroups = when {
            requiredKey == null -> emptyList()
            host == "youtube.com" && requiredKey == "SAPISID" ->
                checkNotNull(REQUIRED_SITE_AUTH["YouTube"]).requiredGroups
            (host == "x.com" || host == "twitter.com") && requiredKey == "auth_token" ->
                checkNotNull(REQUIRED_SITE_AUTH["X"]).requiredGroups
            else -> listOf(setOf(requiredKey))
        }
        val hasKey = requiredGroups.isNotEmpty() && requiredGroups.all { alternatives ->
            alternatives.any { required ->
                cookies.values.any { cookie ->
                    cookie.name == required && domainMatchesHost(cookie.domain, authRequestHost)
                }
            }
        }
        val file = cookieFile(context)
        synchronized(fileLock) {
            val existing = runCatching { readLinesOrThrow(file) }.getOrElse {
                return@withContext CookieSaveResult(0, false)
            }

            // 只保护仍有效的旧凭证；空值、过期值和损坏 expiry 都不算登录。
            val oldSiteHasKey = requiredGroups.isNotEmpty() && requiredGroups.all { alternatives ->
                alternatives.any { required ->
                    existing.any { line ->
                        if (!isCookieLine(line) || lineName(line) != required || lineValue(line) == null) return@any false
                        isUnexpired(line.split('\t')[4]) &&
                            lineDomain(line)?.let { domainMatchesHost(it, authRequestHost) } == true
                    }
                }
            }
            if (requiredKey != null && !hasKey && oldSiteHasKey) {
                return@withContext CookieSaveResult(0, false)
            }

            // 多组凭证必须完整替换，避免轮询中间态破坏原本可用的登录。
            if (requiredGroups.size > 1 && !hasKey) {
                return@withContext CookieSaveResult(0, false)
            }

            if (cookies.isEmpty()) {
                return@withContext CookieSaveResult(0, false)
            }

            // 替换该站点旧条目,保留其他站点
            val kept = existing.filter { line ->
                lineDomain(line)?.let { d -> domains.none { domain -> sameSite(d, domain) } } != false
            }.filter(::isCookieLine)

            val newLines = cookies.values.map(ExportCookie::netscapeLine)
            writeAtomically(
                file,
                (listOf("# Netscape HTTP Cookie File") + kept + newLines).joinToString("\n", postfix = "\n"),
            )
            CookieSaveResult(cookies.size, hasKey)
        }
    }
}
