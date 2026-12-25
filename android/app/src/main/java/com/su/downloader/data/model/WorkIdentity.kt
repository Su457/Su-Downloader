package com.su.downloader.data.model

import java.net.URI

internal class WorkIdentity(private val site: String, mediaId: String, webpageUrl: String) {
    private val category = canonicalSite(site)
    val id = mediaId.trim().ifEmpty { extractId(category, webpageUrl) }
    val url = canonicalUrl(webpageUrl)

    val siteAliases: List<String>
        get() {
            val aliases = when (category) {
                "抖音" -> listOf("Douyin")
                "Twitter" -> listOf("X", "x.com")
                "Bilibili" -> listOf("BiliBili", "b23.tv")
                "YouTube" -> listOf("Youtube", "youtu.be")
                "小红书" -> listOf("Xiaohongshu", "XiaoHongShu", "xhslink.com", "xhslink.cn")
                else -> emptyList()
            }
            return (aliases + category + site.trim()).flatMap { listOf(it, it.lowercase(), it.uppercase()) }.distinct()
        }

    fun matches(otherSite: String, otherId: String, otherUrl: String): Boolean {
        if (category != canonicalSite(otherSite)) return false
        if (id.isNotEmpty()) {
            val candidate = otherId.trim().ifEmpty { extractId(category, otherUrl) }
            if (candidate.isNotEmpty()) return id == candidate
        }
        return url.isNotEmpty() && url == canonicalUrl(otherUrl)
    }

    private companion object {
        val patterns = mapOf(
            "抖音" to Regex("""/(?:video|note)/(\d+)"""),
            "Twitter" to Regex("""/status/(\d+)"""),
            "Bilibili" to Regex("""/(BV[0-9A-Za-z]+|av\d+)(?:/|$)"""),
            "YouTube" to Regex("""(?:[?&]v=|youtu\.be/|/shorts/)([A-Za-z0-9_-]{11})(?:[/?&#]|$)"""),
            "小红书" to Regex("""/(?:explore|discovery/item)/([0-9a-fA-F]+)"""),
        )
        val tracking = setOf("spm_id_from", "vd_source", "share_source", "share_from", "share_medium")

        fun canonicalSite(site: String): String {
            val name = site.trim()
            return when (name.lowercase()) {
                "x" -> "Twitter"
                "抖音", "小红书" -> name
                else -> SiteDirectories.forSite(name).takeUnless { it == "Other" } ?: name.lowercase()
            }
        }

        fun extractId(category: String, url: String): String {
            val pattern = patterns[category] ?: return ""
            val target = if (category == "YouTube") url else url.substringBefore('?').substringBefore('#')
            return pattern.find(target)?.groupValues?.get(1).orEmpty()
        }

        fun canonicalUrl(raw: String): String {
            val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return ""
            val authority = uri.rawAuthority?.lowercase() ?: return ""
            val scheme = uri.scheme?.lowercase() ?: return ""
            val query = uri.rawQuery.orEmpty().split('&').filterNot {
                val key = it.substringBefore('=').lowercase()
                it.isEmpty() || key.startsWith("utm_") || key in tracking
            }.sorted().joinToString("&")
            val base = "$scheme://$authority${uri.rawPath.orEmpty().trimEnd('/')}"
            return if (query.isEmpty()) base else "$base?$query"
        }
    }
}
