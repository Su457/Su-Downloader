package com.su.downloader.data

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * WebView 内置登录的 Cookie 存取。
 * 全部站点共用一个 Netscape cookies.txt(与浏览器导出格式一致,yt-dlp 按域名自动匹配);
 * 每次保存只替换目标站点自己的条目,其他站点的 Cookie 保留。
 */
object CookieStore {

    /** 内置登录支持的站点:显示名 → 站点域名 */
    val SITES = linkedMapOf(
        "YouTube" to "youtube.com",
        "Bilibili" to "bilibili.com",
        "X" to "x.com",
        "抖音" to "douyin.com",
    )

    data class CookieSaveResult(val savedCount: Int, val hasAuthKey: Boolean)

    fun cookiesDir(context: Context): File = File(context.filesDir, "cookies").apply { mkdirs() }

    /** 所有站点共用的 Cookie 文件 */
    fun cookieFile(context: Context): File = File(cookiesDir(context), "cookies.txt")

    /** 行 → 域名(去掉前导点);注释行返回 null */
    private fun lineDomain(line: String): String? {
        if (line.isBlank() || line.startsWith("#")) return null
        val d = line.substringBefore('\t').removePrefix(".").trim().lowercase()
        return d.ifBlank { null }
    }

    private fun lineName(line: String): String? =
        line.split('\t').getOrNull(5)?.trim()?.ifBlank { null }

    /** 该 Cookie 行是否属于 [host] 及其父域 */
    private fun sameSite(lineDomain: String, host: String): Boolean {
        var h = host.lowercase()
        while (true) {
            if (h == lineDomain) return true
            if (!h.contains('.')) return false
            h = h.substringAfter('.')
        }
    }

    /**
     * 迁移旧版"按站点分文件"的数据到共享 cookies.txt,然后删除旧文件。
     * 幂等,可安全地每次启动调用。
     */
    fun migrateLegacy(context: Context) {
        val dir = cookiesDir(context)
        val target = cookieFile(context)
        val merged = mutableListOf<String>()
        val seen = HashSet<String>()

        fun addLine(line: String) {
            val parts = line.split('\t')
            if (parts.size != 7) return
            val key = parts[0].removePrefix(".") + "|" + parts[5]
            if (seen.add(key)) merged += line
        }

        if (target.exists()) {
            runCatching { target.readLines() }.getOrDefault(emptyList())
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .forEach { addLine(it) }
        }
        dir.listFiles { f -> f.name.endsWith(".cookies.txt") && f.name != "cookies.txt" }?.forEach { legacy ->
            runCatching { legacy.readLines() }.getOrDefault(emptyList())
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .forEach { addLine(it) }
            legacy.delete()
        }
        if (merged.isNotEmpty()) {
            target.writeText((listOf("# Netscape HTTP Cookie File") + merged).joinToString("\n", postfix = "\n"))
        }
    }

    /** 已保存登录的站点(域名 → 显示名) */
    fun savedSites(context: Context): List<String> {
        val file = cookieFile(context)
        if (!file.exists()) return emptyList()
        val domains = runCatching { file.readLines() }.getOrDefault(emptyList())
            .mapNotNull { lineDomain(it) }
            .filter { it.contains('.') }  // 过滤爬域爬到的裸 TLD(com 等)
            .distinct()
        return domains.map { domain ->
            SITES.entries.firstOrNull { domain.endsWith(it.value) }?.key ?: domain
        }.distinct()
    }

    /** 清除 Cookie;[site] 为站点显示名或域名,null 表示全部清除 */
    fun clear(context: Context, site: String? = null) {
        val file = cookieFile(context)
        if (site == null) {
            file.delete()
            return
        }
        val domain = SITES[site] ?: site.lowercase()
        if (!file.exists()) return
        val kept = runCatching { file.readLines() }.getOrDefault(emptyList())
            .filter { lineDomain(it)?.let { d -> !sameSite(d, domain) } != false }
        if (kept.none { it.isNotBlank() && !it.startsWith("#") }) file.delete()
        else file.writeText(kept.joinToString("\n", postfix = "\n"))
    }

    /**
     * 从 WebView 抓取 [siteUrl] 所属域名(及其父域)的全部 Cookie,
     * 合并进共享 cookies.txt:只替换该站点旧条目,其他站点保留。
     * 始终从站点自身域名收 Cookie(与 WebView 当前停留页面无关)。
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
        val host = Uri.parse(siteUrl).host ?: return@withContext CookieSaveResult(0, false)

        val cookies = LinkedHashMap<String, Pair<String, String>>() // name -> (value, domain)
        var domain = host
        while (true) {
            for (scheme in listOf("https", "http")) {
                manager.getCookie("$scheme://$domain")?.let { raw ->
                    raw.split(";").forEach { entry ->
                        val idx = entry.indexOf('=')
                        if (idx > 0) {
                            val name = entry.substring(0, idx).trim()
                            val value = entry.substring(idx + 1).trim()
                            if (name.isNotEmpty() && !cookies.containsKey(name)) {
                                cookies[name] = value to domain
                            }
                        }
                    }
                }
            }
            if (!domain.contains('.')) break
            domain = domain.substringAfter('.')
        }

        val hasKey = requiredKey != null && cookies.containsKey(requiredKey)
        val file = cookieFile(context)
        val existing = runCatching { if (file.exists()) file.readLines() else emptyList() }.getOrDefault(emptyList())

        // 保护:新抓取缺关键登录凭证而旧条目里有 → 不动旧条目
        val oldSiteHasKey = requiredKey != null && existing.any {
            lineDomain(it)?.let { d -> sameSite(d, host) } == true && lineName(it) == requiredKey
        }
        if (requiredKey != null && !hasKey && oldSiteHasKey) {
            return@withContext CookieSaveResult(0, false)
        }

        if (cookies.isEmpty()) {
            return@withContext CookieSaveResult(0, false)
        }

        // 替换该站点旧条目,保留其他站点
        val kept = existing.filter { line ->
            lineDomain(line)?.let { d -> !sameSite(d, host) } != false
        }.filter { it.isNotBlank() && !it.startsWith("#") }

        val expiry = System.currentTimeMillis() / 1000 + 3600L * 24 * 730
        val newLines = cookies.map { (name, pair) ->
            ".${pair.second}\tTRUE\t/\tTRUE\t$expiry\t$name\t${pair.first}"
        }
        file.writeText((listOf("# Netscape HTTP Cookie File") + kept + newLines).joinToString("\n", postfix = "\n"))
        CookieSaveResult(cookies.size, hasKey)
    }
}
