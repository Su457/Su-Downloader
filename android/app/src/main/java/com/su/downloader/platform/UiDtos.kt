package com.su.downloader.platform

import android.net.Uri
import android.os.Build
import com.su.downloader.BuildConfig
import com.su.downloader.SuApp
import com.su.downloader.data.CookieStore
import com.su.downloader.data.HistoryDb
import com.su.downloader.data.model.*
import java.io.File
import org.json.JSONObject

private fun List<String>.insidePrivateRoot(root: String?): Boolean =
    root != null && isNotEmpty() && all { it.startsWith(root + File.separator) }

internal fun taskActions(task: DownloadTask, privateRoot: String? = null): List<String> = buildList {
    if (task.status == TaskStatus.PAUSED) add("resume")
    else if (task.status in TaskStatus.ACTIVE && task.status != TaskStatus.PROCESSING) add("pause")
    if (task.status in TaskStatus.ACTIVE || task.status == TaskStatus.QUEUED) add("cancel")
    if (task.status in TaskStatus.TERMINAL) { add("retry"); add("remove") }
    if (task.failedIndices.isNotEmpty() &&
        (task.status == TaskStatus.COMPLETED || task.status == TaskStatus.FAILED)
    ) add("retryFailedItems")
    if (task.status == TaskStatus.FAILED && task.url.isNotBlank()) add("reparse")
    val outputs = task.outputFiles.ifEmpty { listOfNotNull(task.resultPath.takeIf(String::isNotBlank)) }
    if (task.status == TaskStatus.COMPLETED && outputs.isNotEmpty()) {
        add("open"); add("folder")
        if (outputs.any { it.startsWith("content://") || File(it).exists() }) {
            add("share")
            if (outputs.insidePrivateRoot(privateRoot) ||
                (privateRoot == null && task.storageMode == "private" && outputs.none { it.startsWith("content://") })
            ) add("saveToGallery")
        }
    }
}
internal fun DownloadTask.toUi(privateRoot: String? = null) = mapOf(
    "taskId" to taskId, "url" to url, "title" to title, "thumbnail" to thumbnail,
    "site" to site, "status" to status, "progress" to progress.toDouble(),
    "speed" to speed, "downloadedBytes" to downloadedBytes, "totalBytes" to totalBytes,
    "eta" to eta, "detail" to detailText(), "resultPath" to resultPath, "outputFiles" to outputFiles,
    "error" to error, "mediaKind" to mediaKind.name, "createdAt" to createdAt,
    "diagnosis" to if (status == TaskStatus.FAILED) diagnoseParseFailure(url, error) else null,
    "isAudio" to (downloadType == DownloadType.AUDIO || downloadType == DownloadType.MP3),
    "isCollection" to downloadBackend.isCollection,
    "pausedBySystem" to (status == TaskStatus.PAUSED && pausedBySystem),
    "selectedIndices" to selectedIndices, "failedIndices" to failedIndices,
    "storageMode" to storageMode,
    "quality" to quality, "fileFormat" to fileFormat, "actions" to taskActions(this, privateRoot),
)
internal fun ParsedVideo.toUi() = mapOf(
    "id" to id, "title" to title, "uploader" to uploader, "duration" to duration,
    "thumbnail" to thumbnail, "url" to webpageUrl, "site" to site,
    "estimatedSize" to estimatedSize, "bestVideoEdge" to bestVideoEdge,
    "mediaKind" to mediaKind.name, "downloadBackend" to downloadBackend.name,
    "sourceExtension" to sourceExtension, "imageCount" to imageCount,
    "videoCount" to videoCount, "motionCount" to motionCount, "gifCount" to gifCount,
    "douyinFastResult" to douyinFastResult,
    "items" to items.map {
        mapOf(
            "index" to it.index, "key" to it.key, "kind" to it.kind, "thumbnail" to it.thumbnail,
            "duration" to it.duration, "width" to it.width, "height" to it.height,
        )
    },
)
internal fun DuplicateMatch.toUi() = mapOf(
    "source" to source, "historyId" to historyId, "taskId" to taskId, "title" to title,
    "status" to status, "downloadTime" to downloadTime, "quality" to quality, "recordedEdge" to recordedEdge,
    "fileSize" to fileSize, "savePath" to savePath, "fileExists" to fileExists,
    "canUpgradeQuality" to canUpgradeQuality, "currentBestEdge" to currentBestEdge,
)
internal fun BatchParseState.toUi() = mapOf(
    "active" to active, "total" to total, "completed" to completed,
    "succeeded" to succeeded, "failed" to failed, "currentUrl" to currentUrl,
    "items" to items.map {
        mapOf("url" to it.url, "status" to it.status.name.lowercase(), "title" to it.title, "error" to it.error)
    },
)
internal fun ParseSnapshot.toUi() = mapOf(
    "generation" to generation, "url" to url, "parsing" to parsing,
    "error" to error, "parsed" to parsed?.toUi(), "autoDownload" to autoDownload,
    "diagnosis" to diagnosis,
    "duplicate" to if (parsed != null) duplicate?.toUi() else null,
)
internal fun CookieStore.SiteStatus.toUi() = mapOf(
    "name" to name, "domain" to domain, "saved" to saved,
    "status" to status, "expiresAt" to expiresAt, "custom" to (name !in CookieStore.SITES),
)
/** null means the provider could not confirm presence or absence (e.g. revoked access). */
internal fun contentExists(uri: Uri): Boolean? = runCatching {
    SuApp.instance.contentResolver.query(uri, arrayOf("_display_name"), null, null, null)
        ?.use { it.moveToFirst() }
}.getOrNull()

internal fun HistoryRecord.hasExistingFiles(outputs: List<String> = associatedFiles(this)) =
    outputs.isNotEmpty() || (outputFiles.isEmpty() && savePath.startsWith("content://") &&
        contentExists(Uri.parse(savePath)) == true)

internal fun HistoryRecord.toUi(
    outputs: List<String> = associatedFiles(this), privateRoot: String? = null,
): Map<String, Any?> = mapOf(
    "id" to id, "taskId" to taskId, "title" to title, "url" to url,
    "savePath" to savePath, "fileSize" to fileSize, "downloadTime" to downloadTime,
    "status" to status, "site" to site, "thumbnail" to thumbnail, "error" to error,
    "mediaKind" to HistoryDb.mediaKindOf(optionsJson).name,
    "isAudio" to (HistoryDb.downloadTypeOf(optionsJson) in setOf(DownloadType.AUDIO, DownloadType.MP3)),
    "fileExists" to hasExistingFiles(outputs),
    "canSaveToGallery" to (status == TaskStatus.COMPLETED && outputs.insidePrivateRoot(privateRoot)),
    "associatedFiles" to outputs,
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
internal fun associatedFiles(record: HistoryRecord): List<String> = historyFilePlan(record).refs.filter {
    !it.startsWith("content://") || contentExists(Uri.parse(it)) == true
}

internal fun AppUpdateState.toUi(): Map<String, Any?> = mapOf(
    "status" to status, "currentVersion" to currentVersion, "latestVersion" to latestVersion,
    "channel" to channel, "releaseNotes" to releaseNotes, "releaseUrl" to releaseUrl,
    "assetName" to assetName, "assetSize" to assetSize, "downloadedBytes" to downloadedBytes,
    "progress" to progress, "downloadedPath" to downloadedPath, "error" to error,
    "checkedAt" to checkedAt,
)

internal fun AppConfig.toUi(): Map<String, Any?> = mapOf(
    "appVersion" to BuildConfig.VERSION_NAME,
    "updateChannel" to updateChannel,
    "onboardingCompleted" to onboardingCompleted,
    "notificationTipPending" to notificationTipPending,
    "completionTipPending" to completionTipPending,
    "migrationTipDismissed" to migrationTipDismissed,
    "legacyPublicStoragePermission" to (Build.VERSION.SDK_INT < 29),
    "shareMode" to shareMode,
    "defaultDirectory" to defaultDirectory,
    "usePublicStorage" to usePublicStorage,
    "storageMode" to storageMode,
    "customTreeUri" to customTreeUri,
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
    "wifiOnly" to wifiOnly,
    "mobileDataWarnMb" to mobileDataWarnMb,
    "autoResumeOnNetwork" to autoResumeOnNetwork,
    "proxyType" to proxyType,
    "proxyUrl" to proxyUrl,
    "douyinParseMode" to douyinParseMode,
    "ytDlpArgs" to ytDlpArgs,
    "appLanguage" to appLanguage,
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
    "clipboardAutoDetect" to clipboardAutoDetect,
    "saveHistory" to saveHistory,
)
