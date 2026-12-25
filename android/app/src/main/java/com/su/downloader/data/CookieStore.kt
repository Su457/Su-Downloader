package com.su.downloader.data

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import androidx.webkit.CookieManagerCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * WebView 内置登录的 Cookie 存取。
 * 各站点共用加密凭证库，仅为解析器生成短期 Netscape 快照。
 * 每次保存只替换目标站点自己的条目,其他站点的 Cookie 保留。
 */
object CookieStore {

    private val fileLock = Any()
    // WebView 清理有异步回调，不能在等待期间占用 fileLock 或让旧会话重新导出。
    private val webViewLock = Mutex()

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

    /** 登录页和本地检查共享必要的 Cookie 组。 */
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
        "抖音" to AuthRule("www.douyin.com", listOf(setOf("sessionid", "sessionid_ss"))),
        "小红书" to AuthRule("www.xiaohongshu.com", listOf(setOf("web_session"))),
    )

    private const val HTTP_ONLY_PREFIX = "#HttpOnly_"

    data class CookieSaveResult(val savedCount: Int, val hasAuthKey: Boolean)

    fun cookiesDir(context: Context): File = File(context.noBackupFilesDir, "cookies").apply { mkdirs() }

    fun cookieFile(context: Context): File = File(cookiesDir(context), "cookies.enc")

    fun savedFile(context: Context): File? = cookieFile(context).takeIf { it.isFile }

    fun snapshotDir(context: Context) = File(context.cacheDir, "yt-cookie-snapshots")

    private fun legacyDir(context: Context) = File(context.filesDir, "cookies")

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

    internal fun readLinesOrThrow(file: File, cipher: CookieCipher = CookieCipher.android): List<String> {
        val source = if (file.exists()) file else File(file.path + ".bak")
        if (!source.exists()) return emptyList()
        val bytes = source.readBytes()
        val plain = when {
            source.name.removeSuffix(".bak") == "cookies.enc" || CookieCipher.hasHeader(bytes) -> cipher.decrypt(bytes)
            else -> bytes // Legacy Netscape imports and parser fixtures only.
        }
        return plain.inputStream().bufferedReader(Charsets.UTF_8).use { it.readLines() }
    }

    private fun readLines(file: File): List<String> =
        runCatching { readLinesOrThrow(file) }.getOrDefault(emptyList())

    // Same-directory rename replaces the previous version atomically on Android.
    private fun writeAtomically(file: File, text: String, cipher: CookieCipher = CookieCipher.android) {
        val encrypted = cipher.encrypt(text.toByteArray(Charsets.UTF_8))
        val temp = File(file.path + ".new")
        try {
            FileOutputStream(temp).use {
                it.write(encrypted)
                it.fd.sync()
            }
            val backup = File(file.path + ".bak")
            if (!temp.renameTo(file)) {
                // Windows cannot rename over an existing file. Keep the previous version recoverable.
                check(file.exists()) { "保存凭证失败，请重试" }
                deleteCredential(backup)
                check(file.renameTo(backup)) { "保存凭证失败，请重试" }
                if (!temp.renameTo(file)) {
                    check(backup.renameTo(file)) { "凭证恢复失败，已保留备份" }
                    error("保存凭证失败，请重试")
                }
            }
            deleteCredential(backup)
        } finally {
            temp.delete()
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
    private fun expiry(expiryText: String): Long? =
        expiryText.trim().ifEmpty { "0" }.toLongOrNull()?.takeIf { it >= 0 }

    private fun isUnexpired(expiryText: String, nowSeconds: Long = System.currentTimeMillis() / 1000): Boolean =
        expiry(expiryText)?.let { it == 0L || it > nowSeconds } == true

    private fun legacyFiles(target: File, oldDir: File): List<File> =
        listOf(oldDir, checkNotNull(target.parentFile)).flatMap { dir ->
            dir.listFiles().orEmpty().filter { file ->
                val name = file.name.removeSuffix(".bak").removeSuffix(".new")
                file.isFile && (name == "cookies.txt" || name.endsWith(".cookies.txt"))
            }
        }

    private fun deleteCredential(file: File) {
        check(!file.exists() || file.delete()) { "清除凭证失败，请重试" }
    }

    fun migrateLegacy(context: Context) =
        migrateLegacy(cookieFile(context), legacyDir(context), CookieCipher.android)

    internal fun migrateLegacy(target: File, oldDir: File, cipher: CookieCipher) {
        synchronized(fileLock) {
            val files = legacyFiles(target, oldDir)
            if (files.isEmpty()) return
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

            val existing = readLinesOrThrow(target, cipher)
            val diagnosticOnly = linkedSetOf<String>()
            fun merge(line: String) {
                if (isCookieLine(line) && !addLine(line)) diagnosticOnly += line
            }
            // AtomicFile .bak is the last committed data if a legacy write was interrupted.
            val bases = files.map { File(it.path.removeSuffix(".bak").removeSuffix(".new")) }.distinct()
            for (base in bases.sortedBy { it.name == "cookies.txt" }) {
                val backup = readLinesOrThrow(File(base.path + ".bak"), cipher)
                val rows = when {
                    backup.any(::isCookieLine) -> backup
                    base.isFile -> readLinesOrThrow(base, cipher)
                    else -> readLinesOrThrow(File(base.path + ".new"), cipher)
                }
                rows.forEach(::merge)
            }
            existing.forEach(::merge)
            val rows = selected.values.map { it.line } + diagnosticOnly
            if (rows.isNotEmpty()) {
                val merged = listOf("# Netscape HTTP Cookie File") + rows
                if (merged != existing) writeAtomically(target, merged.joinToString("\n", postfix = "\n"), cipher)
            }
            // Only consume plaintext after the encrypted replacement has been committed.
            files.forEach(::deleteCredential)
        }
    }

    internal data class SiteStatus(
        val name: String, val domain: String, val status: String, val expiresAt: Long? = null,
    ) {
        val saved get() = status == "valid" || status == "expiring" || status == "unverified"
    }

    private const val WARNING_SECONDS = 7 * 86400L

    // 预设站点按根域分组。自定义站点按文件中的精确域名管理，避免误删同一父域下的其他站点。
    internal fun builtInSite(host: String): String? = SITES.entries.firstOrNull { (_, root) ->
        relatedDomains(root).any { host == it || host.endsWith(".$it") }
    }?.key

    private fun siteOf(domain: String): String? {
        if (!domain.contains('.') || runCatching { URI("https://$domain").host }.getOrNull() != domain) return null
        return builtInSite(domain) ?: domain
    }

    internal fun loginSites(context: Context): List<SiteStatus> =
        inspectSites(synchronized(fileLock) { readLinesOrThrow(cookieFile(context)) })

    internal fun inspectSites(
        lines: List<String>, nowSeconds: Long = System.currentTimeMillis() / 1000,
    ): List<SiteStatus> {
        val grouped = lines.groupBy { lineDomain(it)?.let(::siteOf) }
        val names = SITES.keys + grouped.keys.filterNotNull()
        return names.map { name ->
            val domain = SITES[name] ?: name
            val rows = grouped[name].orEmpty()
            if (rows.isEmpty()) return@map SiteStatus(name, domain, "missing")
            val rule = REQUIRED_SITE_AUTH[name]
            // 没有站点规则时只能判断是否还存在未过期的 Cookie，不能断言登录成功。
            val groups = rule?.requiredGroups ?: listOf(emptySet())
            val deadlines = groups.map { alternatives ->
                rows.mapNotNull { row ->
                    val fields = row.split('\t')
                    if (fields[5].isBlank() || fields[6].isBlank()) return@mapNotNull null
                    if (rule != null) {
                        val host = lineDomain(row) ?: return@mapNotNull null
                        if (fields[5] !in alternatives || !domainMatchesHost(host, rule.requestHost)) return@mapNotNull null
                    }
                    // 同一组任选其一，按最晚的有效期判断。会话 Cookie 无已知截止时间。
                    expiry(fields[4])?.let { if (it == 0L) Long.MAX_VALUE else it }
                }.maxOrNull()
            }
            val end = deadlines.filterNotNull().minOrNull()?.takeUnless { it == Long.MAX_VALUE }
            val status = when {
                end != null && end <= nowSeconds -> "expired"
                null in deadlines -> "incomplete"
                rule == null -> "unverified"
                end != null && end - nowSeconds <= WARNING_SECONDS -> "expiring"
                else -> "valid"
            }
            SiteStatus(name, domain, status, end)
        }
    }

    fun hasUsableXAuth(context: Context): Boolean =
        hasUsableAuth(cookieFile(context), checkNotNull(REQUIRED_SITE_AUTH["X"]))

    fun hasUsableYouTubeAuth(context: Context): Boolean =
        hasUsableYouTubeAuth(cookieFile(context))

    internal fun hasUsableYouTubeAuth(file: File): Boolean =
        hasUsableAuth(file, checkNotNull(REQUIRED_SITE_AUTH["YouTube"]))

    private fun hasUsableAuth(file: File, rule: AuthRule): Boolean {
        val lines = synchronized(fileLock) { readLines(file) }
        return rule.requiredGroups.all { alternatives ->
            alternatives.any { name -> hasUsableCookie(lines, rule.requestHost, name) }
        }
    }

    internal fun hasUsableCookie(file: File, requestHost: String, requiredName: String): Boolean =
        hasUsableCookie(synchronized(fileLock) { readLines(file) }, requestHost, requiredName)

    private fun hasUsableCookie(lines: List<String>, requestHost: String, requiredName: String): Boolean {
        val nowSeconds = System.currentTimeMillis() / 1000
        return lines.any { line ->
            if (!isCookieLine(line)) return@any false
            val parts = line.split('\t')
            isUnexpired(parts[4], nowSeconds) && parts[5] == requiredName && parts[6].isNotBlank() &&
                lineDomain(line)?.let { domainMatchesHost(it, requestHost) } == true
        }
    }

    internal fun partitionSite(lines: List<String>, site: String): Pair<List<String>, List<String>> {
        require(site.isNotBlank()) { "请选择要清除的站点" }
        val split = lines.partition { lineDomain(it)?.let(::siteOf) == site }
        require(site in SITES || split.first.isNotEmpty()) { "站点已变化，请刷新后重试" }
        return split
    }

    /** 只有显式的全部清除命令传 null。返回 false 表示浏览器只能尽力清理。 */
    suspend fun clear(context: Context, site: String? = null): Boolean = webViewLock.withLock {
        // 用户已确认后即使 Activity 重建也要完成两处清理；浏览器回调有独立超时。
        withContext(NonCancellable) { clearLocked(context.applicationContext, site) }
    }

    private suspend fun clearLocked(context: Context, site: String?): Boolean {
        val keys = try {
            withContext(Dispatchers.IO) {
                clearFiles(cookieFile(context), legacyDir(context), snapshotDir(context), site, CookieCipher.android)
            }
        } catch (error: Exception) {
            if (site == null) SiteCookieCleaner.clear(null, null, emptyList())
            throw error
        }
        val roots = site?.let { SITES[it] }?.let(::relatedDomains)
        return SiteCookieCleaner.clear(site, roots, keys)
    }

    internal fun clearFiles(
        file: File, oldDir: File, snapshots: File, site: String?, cipher: CookieCipher,
    ): List<WebCookieKey> = synchronized(fileLock) {
        if (site == null) {
            // Full reset must also work after key loss or a failed migration.
            val files = legacyFiles(file, oldDir) + listOf(file, File(file.path + ".bak"), File(file.path + ".new"))
            val deleted = files.map { !it.exists() || it.delete() }
            check(snapshots.deleteRecursively() && deleted.all { it }) { "清除凭证失败，请重试" }
            return@synchronized emptyList()
        }
        migrateLegacy(file, oldDir, cipher)
        val (removed, kept) = partitionSite(readLinesOrThrow(file, cipher), site)
        if (removed.isNotEmpty()) {
            if (kept.none(::isCookieLine)) deleteCredential(file)
            else writeAtomically(file, kept.joinToString("\n", postfix = "\n"), cipher)
        }
        removed.map { row ->
            val fields = row.split('\t')
            WebCookieKey(checkNotNull(lineDomain(row)), fields[2], fields[5])
        }
    }

    internal fun matchesLoginCookies(site: String, header: String?): Boolean {
        val rule = REQUIRED_SITE_AUTH[site] ?: return false
        val names = cookieNameValuePairs(header.orEmpty()).mapTo(mutableSetOf()) { it.first }
        return rule.requiredGroups.all { group -> group.any(names::contains) }
    }

    fun webViewHasUsableAuth(site: String): Boolean {
        val rule = REQUIRED_SITE_AUTH[site] ?: return false
        // 只查询实际请求主机，避免把其他子域的会话当成主站登录。
        val header = CookieManager.getInstance().getCookie("https://${rule.requestHost}/")
        return matchesLoginCookies(site, header)
    }

    internal fun canSaveSite(site: String, rows: List<String>): Boolean =
        site in REQUIRED_SITE_AUTH && inspectSites(rows).first { it.name == site }.saved

    // Cancellation can discard the result as withContext returns to its caller.
    internal suspend fun snapshotFor(context: Context, source: File?, prefix: String): File? {
        var snapshot: File? = null
        try {
            withContext(Dispatchers.IO) {
                snapshot = createYtdlpSnapshot(source, snapshotDir(context), prefix)
            }
            return snapshot
        } catch (error: Throwable) {
            snapshot?.delete()
            throw error
        }
    }

    /** 每个进程只拿独立副本，退出时不会重写共享凭证。 */
    fun createYtdlpSnapshot(source: File?, directory: File, prefix: String): File? =
        createYtdlpSnapshot(source, directory, prefix, CookieCipher.android)

    internal fun createYtdlpSnapshot(
        source: File?, directory: File, prefix: String, cipher: CookieCipher,
    ): File? = synchronized(fileLock) {
        if (source == null || !source.exists()) return@synchronized null
        val rows = readLinesOrThrow(source, cipher).filter {
            isCookieLine(it) && lineName(it) != null && lineValue(it) != null && expiry(it.split('\t')[4]) != null
        }
        if (rows.isEmpty()) {
            throw IllegalStateException("Cookie 文件中没有有效凭证，请重新登录后再试")
        }
        // 过期数据只供本地诊断，不传给 yt-dlp 或其他解析器。
        val lines = rows.filter { isUnexpired(it.split('\t')[4]) }
        if (lines.isEmpty()) return@synchronized null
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
     * 从 WebView 抓取 [siteUrl] 对应的规范根域 Cookie，合并进加密凭证库。
     * X 同时检查 x.com/twitter.com，但不会再把父域 Cookie 错写成 .www.x.com。
     * 内置站点先按本地检查规则验证本次导出的完整记录，失败时保留旧凭证。
     */
    suspend fun saveFromWebView(context: Context, siteUrl: String): CookieSaveResult = webViewLock.withLock {
        withContext(Dispatchers.IO) { exportCookies(context, siteUrl) }
    }

    private fun exportCookies(context: Context, siteUrl: String): CookieSaveResult {
        val manager = CookieManager.getInstance()
        manager.flush()
        val host = Uri.parse(siteUrl).host?.removePrefix("www.")
            ?: return CookieSaveResult(0, false)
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

        if (cookies.isEmpty()) return CookieSaveResult(0, false)
        val newLines = cookies.values.map(ExportCookie::netscapeLine)
        val site = builtInSite(host.lowercase())
        if (site != null && !canSaveSite(site, newLines)) return CookieSaveResult(0, false)

        val file = cookieFile(context)
        return synchronized(fileLock) {
            val existing = runCatching { readLinesOrThrow(file) }.getOrElse {
                return CookieSaveResult(0, false)
            }

            // 替换该站点旧条目,保留其他站点
            val kept = existing.filter { line ->
                lineDomain(line)?.let { d -> domains.none { domain -> sameSite(d, domain) } } != false
            }.filter(::isCookieLine)

            writeAtomically(
                file,
                (listOf("# Netscape HTTP Cookie File") + kept + newLines).joinToString("\n", postfix = "\n"),
            )
            CookieSaveResult(cookies.size, site != null)
        }
    }
}
