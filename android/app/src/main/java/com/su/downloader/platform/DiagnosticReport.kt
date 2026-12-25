package com.su.downloader.platform

import android.content.Context
import android.os.Build
import com.su.downloader.data.CookieStore
import com.su.downloader.data.model.AppConfig
import com.su.downloader.engine.YdlEngine

internal object DiagnosticReport {
    // Process-local only. Never retain messages, hostnames, IDs or task objects.
    private val recent = ArrayDeque<String>()

    fun recordParseFailure(message: String) = record("parse", message)
    fun recordTaskFailure(message: String) = record("task", message)

    private fun record(source: String, message: String) {
        val category = failureKind(message)
        synchronized(recent) {
            if (recent.size == 6) recent.removeFirst()
            recent.addLast("$source/$category")
        }
    }

    private fun metadata(value: String?): String = value?.trim()
        ?.takeIf { it.matches(Regex("""[\p{L}\p{N} ._()+-]{1,80}""")) } ?: "unknown"

    @Suppress("DEPRECATION")
    fun build(context: Context, config: AppConfig): String {
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        val root = context.getExternalFilesDir(null) ?: context.filesDir
        val sites = runCatching { CookieStore.loginSites(context) }.getOrNull()
        return buildString {
            appendLine("Su Downloader ${metadata(version)}")
            appendLine("Android SDK ${Build.VERSION.SDK_INT} · ABI ${metadata(Build.SUPPORTED_ABIS.firstOrNull())}")
            appendLine("Device ${metadata(Build.BRAND)} ${metadata(Build.MODEL)}")
            appendLine("yt-dlp ${metadata(YdlEngine.versionName(context))}")
            appendLine("App volume free ${root.usableSpace / (1024 * 1024)} MiB")
            append(summary(config, sites))
        }
    }

    internal fun summary(config: AppConfig, sites: List<CookieStore.SiteStatus>?): String = buildString {
        val mode = AppConfig.resolveStorageMode(config.storageMode, null)
        val protocol = AppConfig.PROXY_CHOICES.firstOrNull { it.first == config.proxyType }?.first ?: "unknown"
        appendLine("Storage $mode")
        appendLine("Proxy enabled=${config.proxyEnabled} protocol=$protocol")
        val counts = listOf("valid", "expiring", "expired").joinToString(" ") { status ->
            "$status=${sites?.count { it.status == status } ?: "unknown"}"
        }
        appendLine("Cookies $counts")
        val failures = synchronized(recent) { recent.joinToString(", ") }
        append("Recent failures ${failures.ifEmpty { "none" }}")
    }
}
