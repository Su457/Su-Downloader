package com.su.downloader.platform

import android.net.Uri
import androidx.datastore.preferences.core.MutablePreferences
import com.su.downloader.BuildConfig
import com.su.downloader.SuApp
import com.su.downloader.data.model.AppConfig
import com.su.downloader.data.model.HistoryRecord
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class BackupImportResult(
    val settingsApplied: Int,
    val historyImported: Int,
    val historySkipped: Int,
    val sourcePackage: String,
    val reselectFolder: Boolean = false,
) {
    fun toMap() = mapOf(
        "settingsApplied" to settingsApplied, "historyImported" to historyImported,
        "reselectFolder" to reselectFolder,
        "historySkipped" to historySkipped, "sourcePackage" to sourcePackage,
    )
}

internal data class ParsedBackup(
    val settings: JSONObject,
    val history: List<HistoryRecord>,
    val sourcePackage: String,
    val reselectFolder: Boolean = false,
)

internal fun sanitizeProxyUrlForBackup(proxyUrl: String): String {
    val raw = proxyUrl.trim()
    val explicit = "://" in raw
    val uri = runCatching { URI(if (explicit) raw else "http://$raw") }.getOrNull() ?: return ""
    val host = uri.host ?: return ""
    if (uri.scheme.lowercase() !in setOf("http", "https", "socks", "socks4", "socks5") ||
        uri.port !in -1..65535 || uri.port == 0) return ""
    return buildString {
        if (explicit) append(uri.scheme).append("://")
        append(host)
        if (uri.port != -1) append(':').append(uri.port)
    }
}

internal object BackupManager {
    private const val MAX_BYTES = 20 * 1024 * 1024
    private const val TOO_LARGE = "备份文件超过 20 MB，无法处理"
    private const val INVALID = "备份文件格式错误，请选择有效的 JSON 备份"

    // Both directions use an allowlist. UI-only flags, SAF grants and future secrets stay local.
    private val keys = setOf(
        "defaultDirectory", "storageMode", "defaultQuality", "defaultFormat", "defaultContentType",
        "autoUpdateYtdlp", "maxConcurrent", "retries", "autoClassify", "conflictAction", "rateLimit",
        "subtitleDownload", "subtitleEmbed", "subtitleLanguage", "proxyEnabled", "proxyType", "proxyUrl",
        "douyinParseMode", "ytDlpArgs", "appLanguage", "themeMode", "themePreset", "dynamicColor", "themeSeed",
        "themeColors", "colorStyle", "glassMode", "pureBlack", "tabAnimation", "textScale",
        "notifyOnComplete", "persistentProgress", "clipboardAutoDetect", "saveHistory", "shareMode",
        "updateChannel",
        "wifiOnly", "mobileDataWarnMb", "autoResumeOnNetwork",
    )
    private val optionKeys = setOf(
        "download_type", "quality", "best_video_edge", "douyin_fast_result", "file_format",
        "gif_compression_enabled", "gif_target_bytes", "filename", "output_dir", "output_files",
        "filename_allocated", "subtitle_languages", "subtitle_download", "subtitle_embed", "media_kind",
        "download_backend", "gallery_selection", "selected_indices", "failed_indices", "image_count",
        "video_count", "motion_count", "gif_count", "twitter_keys", "result_file_count",
    )
    private val sensitive = Regex(
        """(?i)(cookie|authorization|password|passwd|bearer\s|api[_-]?key|access[_-]?token|sessionid|://[^\s/]+@)"""
    )
    private val unsafeArgs = Regex(
        """(?i)(?:^|[\s"'])(?:-[up2]|--(?:username|pass|twofactor|netrc|ap-|add-header|proxy|exec|config|plugin|alias|external-downloader|downloader|postprocessor|extractor-args))"""
    )
    private val secretQuery = Regex(
        """(?i)[?&#](?:[^&=#]*(?:token|signature|cookie|password|session|auth|api[_-]?key|credential)|sig|key)="""
    )
    private val userInfo = Regex("""(?i)^(https?://)[^/?#]*@""")

    private fun cleanUrl(value: String): String {
        val url = value.replace(userInfo, "$1")
        return if (secretQuery.containsMatchIn(url)) url.substringBefore('?').substringBefore('#') else url
    }

    private fun safeOptions(raw: String): String {
        val options = try { JSONObject(raw) } catch (_: JSONException) { return "{}" }
        val result = JSONObject()
        for (key in optionKeys) {
            val value = options.opt(key) ?: continue
            if (value is JSONObject || sensitive.containsMatchIn(value.toString()) ||
                secretQuery.containsMatchIn(value.toString())) continue
            if (value is JSONArray && (0 until value.length()).any {
                    value.opt(it) is JSONObject || value.opt(it) is JSONArray
                }) continue
            if (key == "filename" && ('/' in value.toString() || '\\' in value.toString())) continue
            result.put(key, value)
        }
        return result.toString()
    }

    private fun portableValue(key: String, value: Any?): Any? = when (key) {
        "storageMode" -> if (value == "custom") "public" else value as? String
        "proxyUrl" -> (value as? String)?.let { raw ->
            sanitizeProxyUrlForBackup(raw).takeIf { raw.isBlank() || it.isNotEmpty() }
        }
        "defaultDirectory" -> (value as? String)?.takeIf { path ->
            '\u0000' !in path && "://" !in path && path.split('/', '\\').none { it.trim() == ".." }
        }
        "ytDlpArgs" -> (value as? String)?.takeUnless {
            sensitive.containsMatchIn(it) || secretQuery.containsMatchIn(it) ||
                unsafeArgs.containsMatchIn(it) || '@' in it
        }
        "maxConcurrent", "retries" -> value as? Int
        "themePreset" -> (value as? Int)?.takeIf { it in AppConfig.THEME_PRESETS.indices }
        "themeSeed" -> (value as? Number)?.takeIf {
            (it is Int || it is Long) && it.toLong() in 0L..0xFFFFFFFFL
        }
        else -> value
    }

    fun serialize(config: AppConfig, records: List<HistoryRecord>, packageName: String, exportedAt: String): String {
        val values = config.toUi()
        val settings = JSONObject()
        for (key in keys) {
            val value = portableValue(key, values[key])
            if (value != null || key == "themeSeed") settings.put(key, value ?: JSONObject.NULL)
        }
        val header = JSONObject()
            .put("schemaVersion", 1)
            .put("appVersion", BuildConfig.VERSION_NAME)
            .put("packageName", packageName)
            .put("exportedAt", exportedAt)
            .put("reselectFolder", config.storageMode == "custom")
            .put("settings", settings)
        // Encode one row at a time rather than retaining a second full history as JSON objects.
        return buildString {
            append(header.toString().dropLast(1)).append(",\"history\":[")
            for ((index, row) in records.withIndex()) {
                if (index > 0) append(',')
                append(JSONObject()
                    .put("taskId", row.taskId).put("title", row.title).put("url", cleanUrl(row.url))
                    .put("savePath", row.savePath).put("fileSize", row.fileSize)
                    .put("downloadTime", row.downloadTime).put("status", row.status).put("site", row.site)
                    .put("thumbnail", cleanUrl(row.thumbnail)).put("optionsJson", safeOptions(row.optionsJson))
                    .put("error", row.error.takeUnless {
                        sensitive.containsMatchIn(it) || secretQuery.containsMatchIn(it) || '@' in it
                    }.orEmpty())
                    .put("mediaId", row.mediaId).put("outputFiles", JSONArray(row.outputFiles)))
                require(length <= MAX_BYTES) { TOO_LARGE }
            }
            append("]}")
        }
    }

    internal fun readLimited(input: InputStream, limit: Int = MAX_BYTES): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count == -1) break
            require(out.size() + count <= limit) { TOO_LARGE }
            out.write(buffer, 0, count)
        }
        return out.toString("UTF-8")
    }

    fun parse(json: String): ParsedBackup {
        try {
            val tokens = JSONTokener(json)
            val root = tokens.nextValue() as? JSONObject ?: throw IllegalArgumentException(INVALID)
            require(tokens.nextClean() == '\u0000') { INVALID }
            require(root.opt("schemaVersion") == 1) { "不支持的备份版本，请选择版本 1 的备份" }
            val settings = root.getJSONObject("settings")
            val history = root.getJSONArray("history")
            val records = List(history.length()) { index ->
                val row = history.getJSONObject(index)
                val id = row.opt("taskId") as? String
                require(!id.isNullOrBlank() && id.length <= 256 && id.none { it in "/\\\u0000" } &&
                    id != "." && id != "..") { "备份中的历史任务 ID 无效" }
                val files = row.optJSONArray("outputFiles") ?: JSONArray()
                HistoryRecord(
                    id = 0L, taskId = id, title = row.getString("title"), url = cleanUrl(row.getString("url")),
                    savePath = row.optString("savePath"), fileSize = row.optLong("fileSize"),
                    downloadTime = row.getString("downloadTime"), status = row.getString("status"),
                    site = row.optString("site", "Other"), thumbnail = cleanUrl(row.optString("thumbnail")),
                    optionsJson = safeOptions(row.optString("optionsJson", "{}")), error = row.optString("error"),
                    mediaId = row.optString("mediaId"), outputFiles = List(files.length()) { files.getString(it) },
                )
            }
            return ParsedBackup(settings, records, root.optString("packageName"), root.optBoolean("reselectFolder"))
        } catch (_: JSONException) {
            throw IllegalArgumentException(INVALID)
        } catch (_: StackOverflowError) {
            throw IllegalArgumentException("备份文件嵌套层级过多")
        }
    }

    internal fun applySettings(settings: JSONObject, prefs: MutablePreferences): Int {
        var applied = 0
        for (key in keys) {
            val raw = settings.opt(key)
            if (raw is String && raw.length > 65536) continue
            val value = portableValue(key, raw) ?: continue
            try {
                updateSetting(key, value)(prefs)
                applied++
            } catch (_: IllegalArgumentException) {
                // Invalid setting. Keep the local value and continue with independent preferences.
            } catch (_: JSONException) {
                // Invalid custom palette.
            }
        }
        return applied
    }

    suspend fun exportBackup(app: SuApp, uri: Uri): Map<String, Any> {
        val records = app.historyDb.allRecords()
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())
        val bytes = serialize(app.configStore.config.first(), records, app.packageName, date).toByteArray()
        require(bytes.size <= MAX_BYTES) { TOO_LARGE }
        val output = checkNotNull(app.contentResolver.openOutputStream(uri, "wt")) { "无法写入备份文件" }
        output.use { it.write(bytes) }
        return mapOf("exported" to true, "historyCount" to records.size)
    }

    suspend fun importBackup(app: SuApp, uri: Uri): BackupImportResult {
        val input = checkNotNull(app.contentResolver.openInputStream(uri)) { "无法读取备份文件" }
        val backup = parse(input.use { readLimited(it) })
        val (imported, skipped) = app.historyDb.importRecords(backup.history)
        var applied = 0
        app.configStore.update { prefs -> applied = applySettings(backup.settings, prefs) }
        return BackupImportResult(applied, imported, skipped, backup.sourcePackage, backup.reselectFolder)
    }
}
