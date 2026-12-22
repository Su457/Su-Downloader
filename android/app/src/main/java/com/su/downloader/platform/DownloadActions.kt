package com.su.downloader.platform

import android.content.Context
import com.su.downloader.SuApp
import com.su.downloader.data.CookieStore
import com.su.downloader.data.model.*
import com.su.downloader.engine.GifCompression
import com.su.downloader.engine.YdlEngine
import com.su.downloader.service.DownloadService
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject

data class ParseSnapshot(
    val generation: Long = 0,
    val url: String = "",
    val parsing: Boolean = false,
    val error: String? = null,
    val parsed: ParsedVideo? = null,
    val autoDownload: Boolean = false,
) {
    internal val diagnosis = error?.takeIf(String::isNotBlank)?.let { diagnoseParseFailure(url, it) }
}

/** Application-owned session. Flutter routes, engine detach and Activity recreation do not own work. */
class DownloadActions(private val context: Context) {
    val parsing = MutableStateFlow(ParseSnapshot())
    private var generation = 0L
    private var processId: String? = null
    private var job: Job? = null
    private var enqueuedGeneration: Long? = null

    fun replaceUrl(url: String) {
        if (url == parsing.value.url) return
        stop()
        parsing.value = parsing.value.copy(url = url, parsed = null, error = null)
    }

    fun stop() {
        generation++
        val oldProcess = processId
        processId = null
        job?.cancel()
        job = null
        YdlEngine.cancelParseProcess(oldProcess)
        parsing.value = parsing.value.copy(generation = generation, parsing = false, error = null)
        DownloadService.finishParsing()
    }

    fun parse(text: String, autoDownload: Boolean, forceDouyinHd: Boolean = false) {
        val cleaned = YdlEngine.extractMediaUrl(text)
        require(cleaned.isNotBlank()) { "请先输入链接" }
        stop()
        val attempt = generation
        val pid = YdlEngine.newParseProcessId()
        processId = pid
        parsing.value = ParseSnapshot(attempt, cleaned, true, autoDownload = autoDownload)
        // This call happens on the platform thread during the user's foreground command.
        try {
            DownloadService.startParsing(context, autoDownload)
        } catch (e: Exception) {
            parsing.value = parsing.value.copy(parsing = false, error = e.message)
            throw e
        }
        job = SuApp.instance.appScope.launch(Dispatchers.Main.immediate) {
            try {
                YdlEngine.awaitReady()
                val config = SuApp.configStore.config.first()
                val cookies = CookieStore.cookieFile(context).takeIf { it.exists() }
                val result = YdlEngine.parse(cleaned, config, cookies, pid, forceDouyinHd = forceDouyinHd)
                if (attempt != generation || processId != pid) return@launch
                parsing.value = parsing.value.copy(parsed = result)
                DownloadService.notifyParsingResult(context, true, result.title, autoDownload)
                if (autoDownload) enqueue(emptyMap(), attempt)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt != generation || processId != pid) return@launch
                val message = YdlEngine.cleanError(e.message)
                parsing.value = parsing.value.copy(error = message)
                DownloadService.notifyParsingResult(context, false, message)
            } finally {
                if (attempt == generation && processId == pid) {
                    job = null
                    processId = null
                    parsing.value = parsing.value.copy(parsing = false)
                    DownloadService.finishParsing()
                }
            }
        }
    }

    suspend fun enqueue(options: Map<String, Any?>, expectedGeneration: Long): String {
        require(expectedGeneration == generation) { "解析结果已更新，请重新确认" }
        require(enqueuedGeneration != generation) { "这个任务已经加入队列" }
        val state = parsing.value
        val info = requireNotNull(state.parsed) { "请先完成解析" }
        val config = SuApp.configStore.config.first()
        // DataStore may suspend: recheck after resuming on the platform thread.
        require(expectedGeneration == generation && enqueuedGeneration != generation) { "解析已变化或任务已加入队列" }
        fun text(key: String, fallback: String) = options[key]?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: fallback
        fun flag(key: String, fallback: Boolean) = options[key] as? Boolean ?: fallback
        val baseDir = text("directory", config.defaultDirectory)
        val dir = if (config.autoClassify) "$baseDir/${SiteDirectories.forSite(info.site)}" else baseDir
        val requestedType = DownloadType.from(text("contentType", config.defaultContentType))
        val isGif = info.mediaKind == MediaKind.ANIMATED_GIF
        val isCollection = info.downloadBackend == DownloadBackend.TWITTER_MEDIA
        val selection = GallerySelection.from(text("gallerySelection", if (info.motionCount > 0) "SMART" else "ALL"))
        val gifOnly = isCollection && (info.mediaKind == MediaKind.GIF || selection == GallerySelection.GIF_ONLY)
        val audio = requestedType in setOf(DownloadType.AUDIO, DownloadType.MP3)
        val requestedFormat = text("format", config.defaultFormat).lowercase()
        val format = when {
            isGif || gifOnly -> "gif"
            isCollection -> "mp4"
            audio -> requestedFormat.takeIf { it in setOf("mp3", "flac") } ?: "mp3"
            else -> requestedFormat.takeIf { it in setOf("mp4", "mkv", "webm") } ?: "mp4"
        }
        val task = DownloadTask(
            url = info.webpageUrl,
            title = info.title,
            outputDir = dir,
            filename = text("filename", Formatter.safeFilename(info.title)),
            downloadType = if (isGif || isCollection) DownloadType.VIDEO else requestedType,
            quality = text("quality", config.defaultQuality),
            fileFormat = format,
            gifCompressionEnabled = (isGif || (isCollection && info.gifCount > 0)) &&
                !info.sourceExtension.equals("gif", true) &&
                !state.autoDownload && flag("gifCompression", false),
            gifTargetBytes = GifCompression.targetBytes(text("gifTargetMb", "10").toDoubleOrNull() ?: 10.0),
            subtitleLanguages = text("subtitleLanguages", config.subtitleLanguage).split(',')
                .map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("zh-Hans", "en") },
            subtitleDownload = flag("subtitleDownload", config.subtitleDownload),
            subtitleEmbed = flag("subtitleEmbed", config.subtitleEmbed),
            site = info.site, thumbnail = info.thumbnail,
            mediaKind = info.mediaKind, downloadBackend = info.downloadBackend,
            gallerySelection = selection,
            imageCount = info.imageCount, videoCount = info.videoCount,
            motionCount = info.motionCount, gifCount = info.gifCount,
            twitterKeys = info.twitterKeys,
            conflictAction = config.conflictAction,
        )
        enqueuedGeneration = generation
        SuApp.queueManager.addTask(task)
        if (!DownloadService.isRunning()) runCatching { DownloadService.start(context) }
        parsing.value = ParseSnapshot(generation = generation)
        return task.taskId
    }

    suspend fun retryHistory(record: HistoryRecord) {
        val existing = SuApp.queueManager.task(record.taskId)
        if (existing != null) {
            require(existing.status in TaskStatus.TERMINAL) { "该任务已在下载队列中" }
            SuApp.queueManager.retry(record.taskId)
        } else {
            val options = runCatching { JSONObject(record.optionsJson) }.getOrDefault(JSONObject())
            val config = SuApp.queueManager.config
            fun text(key: String, fallback: String) = options.optString(key).ifBlank { fallback }
            val languages = options.optJSONArray("subtitle_languages")?.let { array ->
                (0 until array.length()).map { array.optString(it) }.filter { it.isNotBlank() }
            }.orEmpty().ifEmpty { config.subtitleLanguage.split(',').map(String::trim).filter(String::isNotBlank) }
            val kind = MediaKind.from(options.optString("media_kind"))
            SuApp.queueManager.addTask(DownloadTask(
                taskId = record.taskId, url = record.url, title = record.title,
                outputDir = text("output_dir", config.defaultDirectory),
                filename = text("filename", Formatter.safeFilename(record.title)),
                downloadType = DownloadType.from(options.optString("download_type")),
                quality = text("quality", "best"),
                fileFormat = if (kind == MediaKind.ANIMATED_GIF) "gif" else text("file_format", "mp4"),
                gifCompressionEnabled = options.optBoolean("gif_compression_enabled", false),
                gifTargetBytes = options.optLong("gif_target_bytes", 10L * 1024 * 1024).coerceAtLeast(1024 * 1024),
                mediaKind = kind,
                downloadBackend = DownloadBackend.from(options.optString("download_backend"), record.site, kind),
                gallerySelection = GallerySelection.from(options.optString("gallery_selection")),
                imageCount = options.optInt("image_count"), videoCount = options.optInt("video_count"),
                motionCount = options.optInt("motion_count"), gifCount = options.optInt("gif_count"),
                twitterKeys = options.optJSONArray("twitter_keys")?.let { keys ->
                    List(keys.length()) { keys.getString(it) }
                }.orEmpty(),
                resultFileCount = options.optInt("result_file_count"),
                subtitleLanguages = languages.ifEmpty { listOf("zh-Hans", "en") },
                subtitleDownload = if (options.has("subtitle_download")) options.optBoolean("subtitle_download") else config.subtitleDownload,
                subtitleEmbed = if (options.has("subtitle_embed")) options.optBoolean("subtitle_embed") else config.subtitleEmbed,
                filenameAllocated = record.status == TaskStatus.FAILED && options.optBoolean("filename_allocated", true),
                site = record.site, thumbnail = record.thumbnail,
            ))
        }
        DownloadService.start(context)
    }

    suspend fun deleteHistory(record: HistoryRecord, withFiles: Boolean) {
        val live = SuApp.queueManager.task(record.taskId)
        require(!withFiles || live == null || live.status in TaskStatus.TERMINAL) { "任务正在使用文件，暂时不能删除" }
        if (withFiles && record.savePath.isNotBlank()) withContext(Dispatchers.IO) {
            val file = File(record.savePath)
            if (file.exists()) {
                if (file.isDirectory) {
                    require(file.canonicalFile.parentFile != null &&
                        com.su.downloader.data.HistoryDb.mediaKindOf(record.optionsJson).isGallery) { "目录类型不匹配，已停止删除" }
                    check(file.deleteRecursively()) { "目录删除失败，历史记录已保留" }
                } else {
                    val subtitles = file.parentFile?.listFiles()?.filter { isAssociatedSubtitle(file, it) }.orEmpty()
                    for (subtitle in subtitles) check(subtitle.delete()) { "字幕删除失败，历史记录已保留" }
                    check(file.delete()) { "文件删除失败，历史记录已保留" }
                }
            }
        }
        SuApp.historyDb.deleteByTaskId(record.taskId)
    }
}
