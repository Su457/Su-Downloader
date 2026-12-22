package com.su.downloader.platform

import android.os.Environment
import com.su.downloader.SuApp
import com.su.downloader.data.CookieStore
import com.su.downloader.data.HistoryDb
import com.su.downloader.data.model.*
import java.io.File
import org.json.JSONObject

internal fun taskActions(task: DownloadTask): List<String> = buildList {
    if (task.status == TaskStatus.PAUSED) add("resume")
    else if (task.status in TaskStatus.ACTIVE && task.status != TaskStatus.PROCESSING) add("pause")
    if (task.status in TaskStatus.ACTIVE || task.status == TaskStatus.QUEUED) add("cancel")
    if (task.status in TaskStatus.TERMINAL) { add("retry"); add("remove") }
    if (task.status == TaskStatus.COMPLETED && task.resultPath.isNotBlank()) { add("open"); add("folder") }
}
internal fun DownloadTask.toUi() = mapOf(
    "taskId" to taskId, "url" to url, "title" to title, "thumbnail" to thumbnail,
    "site" to site, "status" to status, "progress" to progress.toDouble(),
    "speed" to speed, "downloadedBytes" to downloadedBytes, "totalBytes" to totalBytes,
    "eta" to eta, "detail" to detailText(), "resultPath" to resultPath,
    "error" to error, "mediaKind" to mediaKind.name, "createdAt" to createdAt,
    "quality" to quality, "fileFormat" to fileFormat, "actions" to taskActions(this),
)
internal fun ParsedVideo.toUi() = mapOf(
    "id" to id, "title" to title, "uploader" to uploader, "duration" to duration,
    "thumbnail" to thumbnail, "url" to webpageUrl, "site" to site,
    "estimatedSize" to estimatedSize, "bestVideoEdge" to bestVideoEdge,
    "mediaKind" to mediaKind.name, "downloadBackend" to downloadBackend.name,
    "sourceExtension" to sourceExtension, "imageCount" to imageCount,
    "videoCount" to videoCount, "motionCount" to motionCount, "gifCount" to gifCount,
    "douyinFastResult" to douyinFastResult,
)
internal fun ParseSnapshot.toUi() = mapOf(
    "generation" to generation, "url" to url, "parsing" to parsing,
    "error" to error, "parsed" to parsed?.toUi(), "autoDownload" to autoDownload,
    "diagnosis" to diagnosis,
)
internal fun CookieStore.SiteStatus.toUi() = mapOf(
    "name" to name, "domain" to domain, "saved" to saved,
    "status" to status, "expiresAt" to expiresAt, "custom" to (name !in CookieStore.SITES),
)
internal fun HistoryRecord.toUi(): Map<String, Any?> = mapOf(
    "id" to id, "taskId" to taskId, "title" to title, "url" to url,
    "savePath" to savePath, "fileSize" to fileSize, "downloadTime" to downloadTime,
    "status" to status, "site" to site, "thumbnail" to thumbnail, "error" to error,
    "mediaKind" to HistoryDb.mediaKindOf(optionsJson).name,
    "isAudio" to (HistoryDb.downloadTypeOf(optionsJson) in setOf(DownloadType.AUDIO, DownloadType.MP3)),
    "fileExists" to (savePath.isNotBlank() && File(savePath).exists()),
    "associatedFiles" to associatedFiles(this).map { it.absolutePath },
    "quality" to runCatching { JSONObject(optionsJson).optString("quality") }.getOrDefault(""),
    "fileFormat" to runCatching {
        val options = JSONObject(optionsJson)
        if (options.optString("download_backend") == DownloadBackend.TWITTER_MEDIA.name) {
            val selection = GallerySelection.from(options.optString("gallery_selection"))
            buildList {
                if (options.optInt("image_count") > 0 && selection.includesTwitterType("photo")) add("图片")
                if (options.optInt("gif_count") > 0 && selection.includesTwitterType("animated_gif")) add("GIF")
                if (options.optInt("video_count") > 0 && selection.includesTwitterType("video")) add("MP4")
            }.joinToString(" + ")
        } else options.optString("file_format")
    }.getOrDefault(""),
)
internal fun associatedFiles(record: HistoryRecord): List<File> {
    if (record.savePath.isBlank()) return emptyList()
    val file = File(record.savePath)
    if (!file.exists()) return emptyList()
    return listOf(file) + if (file.isFile)
        file.parentFile?.listFiles()?.filter { isAssociatedSubtitle(file, it) }.orEmpty() else emptyList()
}

internal fun AppConfig.toUi(): Map<String, Any?> = mapOf(
    "defaultDirectory" to defaultDirectory,
    "usePublicStorage" to usePublicStorage,
    "defaultQuality" to defaultQuality,
    "defaultFormat" to defaultFormat,
    "defaultContentType" to defaultContentType,
    "autoUpdateYtdlp" to autoUpdateYtdlp,
    "maxConcurrent" to maxConcurrent,
    "retries" to retries,
    "autoClassify" to autoClassify,
    "conflictAction" to conflictAction,
    "rateLimit" to rateLimit,
    "subtitleDownload" to subtitleDownload,
    "subtitleEmbed" to subtitleEmbed,
    "subtitleLanguage" to subtitleLanguage,
    "proxyEnabled" to proxyEnabled,
    "proxyType" to proxyType,
    "proxyUrl" to proxyUrl,
    "douyinParseMode" to douyinParseMode,
    "ytDlpArgs" to ytDlpArgs,
    "themeMode" to themeMode,
    "themePreset" to themePreset,
    "dynamicColor" to dynamicColor,
    "themeSeed" to themeSeed?.toLong()?.and(0xFFFFFFFFL),
    "themeColors" to themeColors,
    "colorStyle" to colorStyle,
    "glassMode" to glassMode,
    "pureBlack" to pureBlack,
    "tabAnimation" to tabAnimation,
    "textScale" to textScale,
    "notifyOnComplete" to notifyOnComplete,
    "persistentProgress" to persistentProgress,
    "storagePermission" to (android.os.Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()),
)
