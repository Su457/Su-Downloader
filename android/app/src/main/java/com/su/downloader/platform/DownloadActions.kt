package com.su.downloader.platform

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.su.downloader.SuApp
import com.su.downloader.data.CookieStore
import com.su.downloader.data.PendingTasks.itemIndices
import com.su.downloader.data.model.*
import com.su.downloader.engine.GifCompression
import com.su.downloader.engine.YdlEngine
import com.su.downloader.service.DownloadService
import java.io.FileNotFoundException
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
    val duplicate: DuplicateMatch? = null,
) {
    internal val diagnosis = error?.takeIf(String::isNotBlank)?.let { diagnoseParseFailure(url, it) }
}

internal fun prepareParseUrl(text: String, isShare: Boolean): String =
    if (isShare) text.trim() else YdlEngine.extractMediaUrl(text)

/** Application-owned session. Flutter routes, engine detach and Activity recreation do not own work. */
class DownloadActions(private val context: Context, private val isShare: Boolean = false) {
    val parsing = MutableStateFlow(ParseSnapshot())
    private var generation = 0L
    private var processId: String? = null
    private var serviceToken: String? = null
    private var job: Job? = null
    private var enqueuedGeneration: Long? = null

    fun replaceUrl(url: String) {
        if (url == parsing.value.url) return
        stop()
        parsing.value = parsing.value.copy(url = url, parsed = null, error = null, duplicate = null)
    }

    fun stop() {
        generation++
        val oldProcess = processId
        val oldToken = serviceToken
        processId = null
        serviceToken = null
        job?.cancel()
        job = null
        YdlEngine.cancelParseProcess(oldProcess)
        parsing.value = parsing.value.copy(generation = generation, parsing = false, error = null)
        if (oldToken != null) DownloadService.finishParsing(oldToken)
    }

    fun parse(text: String, autoDownload: Boolean, forceDouyinHd: Boolean = false) {
        val cleaned = prepareParseUrl(text, isShare)
        require(cleaned.isNotBlank()) { "请先输入链接" }
        stop()
        val attempt = generation
        val pid = YdlEngine.newParseProcessId()
        processId = pid
        parsing.value = ParseSnapshot(attempt, cleaned, true, autoDownload = autoDownload)
        // This call happens on the platform thread during the user's foreground command.
        try {
            DownloadService.startParsing(context, autoDownload, pid)
            serviceToken = pid
        } catch (e: Exception) {
            processId = null
            DiagnosticReport.recordParseFailure(e.message.orEmpty())
            parsing.value = parsing.value.copy(parsing = false, error = e.message)
            throw e
        }
        job = SuApp.instance.appScope.launch(Dispatchers.Main.immediate) {
            try {
                YdlEngine.awaitReady()
                val config = SuApp.configStore.config.first()
                val cookies = CookieStore.savedFile(context)
                val result = YdlEngine.parse(cleaned, config, cookies, pid, forceDouyinHd = forceDouyinHd)
                if (attempt != generation || processId != pid) return@launch
                val duplicate = withContext(Dispatchers.IO) {
                    val history = runCatching {
                        SuApp.historyDb.findCompletedDuplicates(result.site, result.id, result.webpageUrl)
                    }.getOrDefault(emptyList())
                    DuplicateChecker.find(result, SuApp.queueManager.tasks.value, history)
                }
                if (attempt != generation || processId != pid) return@launch
                parsing.value = parsing.value.copy(parsed = result, duplicate = duplicate)
                if (autoDownload) enqueue(emptyMap(), attempt)
                if (!isShare || autoDownload) {
                    DownloadService.notifyParsingResult(context, true, result.title, autoDownload, isShare)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt != generation || processId != pid) return@launch
                val message = YdlEngine.cleanError(e.message)
                DiagnosticReport.recordParseFailure(message)
                parsing.value = parsing.value.copy(error = message)
                if (!isShare || autoDownload) {
                    DownloadService.notifyParsingResult(context, false, message, autoDownload, isShare)
                }
            } finally {
                if (attempt == generation && processId == pid) {
                    val token = serviceToken
                    job = null
                    processId = null
                    serviceToken = null
                    parsing.value = parsing.value.copy(parsing = false)
                    if (token != null) DownloadService.finishParsing(token)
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
        val task = buildTask(info, config, options, state.autoDownload)
        enqueuedGeneration = generation
        parsing.value = ParseSnapshot(generation = generation)
        SuApp.queueManager.addTaskAndWait(task)
        if (!DownloadService.isRunning()) runCatching { DownloadService.start(context) }
        return task.taskId
    }

    /** The batch owns the foreground service and result notification for all its links. */
    internal suspend fun prepareBatchTask(
        url: String, options: Map<String, Any?>, processId: String,
    ): DownloadTask {
        YdlEngine.awaitReady()
        val config = SuApp.configStore.config.first()
        val info = YdlEngine.parse(url, config, CookieStore.savedFile(context), processId)
        currentCoroutineContext().ensureActive()
        return buildTask(info, config, options, autoDownload = true)
    }

    private fun buildTask(
        info: ParsedVideo,
        config: AppConfig,
        options: Map<String, Any?>,
        autoDownload: Boolean,
    ): DownloadTask {
        fun text(key: String, fallback: String) = options[key]?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: fallback
        fun flag(key: String, fallback: Boolean) = options[key] as? Boolean ?: fallback
        val baseDir = text("directory", config.defaultDirectory)
        val dir = if (config.autoClassify) "$baseDir/${SiteDirectories.forSite(info.site)}" else baseDir
        val requestedType = DownloadType.from(text("contentType", config.defaultContentType))
        val isGif = info.mediaKind == MediaKind.ANIMATED_GIF
        val isCollection = info.downloadBackend == DownloadBackend.TWITTER_MEDIA
        val selectedIndices = (options["selectedIndices"] as? List<*>).orEmpty().map { raw ->
            val index = raw as? Int ?: error("无效的图集序号")
            require(index in info.items.indices) { "图集内容已变化，请重新解析" }
            index
        }.distinct().sorted()
        val selection = GallerySelection.from(text("gallerySelection", if (info.motionCount > 0) "SMART" else "ALL"))
        val gifOnly = isCollection && if (selectedIndices.isNotEmpty()) {
            selectedIndices.all { info.items[it].kind == "gif" }
        } else info.mediaKind == MediaKind.GIF || selection == GallerySelection.GIF_ONLY
        val audio = requestedType in setOf(DownloadType.AUDIO, DownloadType.MP3)
        val requestedFormat = text("format", config.defaultFormat).lowercase()
        val format = when {
            isGif || gifOnly -> "gif"
            isCollection -> "mp4"
            audio -> requestedFormat.takeIf { it in setOf("mp3", "flac") } ?: "mp3"
            else -> requestedFormat.takeIf { it in setOf("mp4", "mkv", "webm") } ?: "mp4"
        }
        return DownloadTask(
            url = info.webpageUrl,
            mediaId = info.id,
            bestVideoEdge = info.bestVideoEdge,
            douyinFastResult = info.douyinFastResult,
            title = info.title,
            outputDir = dir,
            storageMode = config.storageMode,
            customTreeUri = config.customTreeUri,
            autoClassify = config.autoClassify,
            filename = Formatter.safeFilename(text("filename", info.title)),
            downloadType = if (isGif || isCollection) DownloadType.VIDEO else requestedType,
            quality = text("quality", config.defaultQuality),
            fileFormat = format,
            gifCompressionEnabled = (isGif || (isCollection && info.gifCount > 0)) &&
                !info.sourceExtension.equals("gif", true) &&
                !autoDownload && flag("gifCompression", false),
            gifTargetBytes = GifCompression.targetBytes(text("gifTargetMb", "10").toDoubleOrNull() ?: 10.0),
            subtitleLanguages = text("subtitleLanguages", config.subtitleLanguage).split(',')
                .map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("zh-Hans", "en") },
            subtitleDownload = flag("subtitleDownload", config.subtitleDownload),
            subtitleEmbed = flag("subtitleEmbed", config.subtitleEmbed),
            site = info.site, thumbnail = info.thumbnail,
            mediaKind = info.mediaKind, downloadBackend = info.downloadBackend,
            gallerySelection = selection,
            selectedIndices = selectedIndices,
            imageCount = info.imageCount, videoCount = info.videoCount,
            motionCount = info.motionCount, gifCount = info.gifCount,
            twitterKeys = info.twitterKeys,
            conflictAction = config.conflictAction,
        )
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
                mediaId = record.mediaId,
                bestVideoEdge = options.optInt("best_video_edge"),
                douyinFastResult = options.optBoolean("douyin_fast_result"),
                outputDir = if (config.autoClassify) "${config.defaultDirectory}/${SiteDirectories.forSite(record.site)}"
                    else config.defaultDirectory,
                storageMode = config.storageMode,
                customTreeUri = config.customTreeUri,
                autoClassify = config.autoClassify,
                conflictAction = config.conflictAction,
                filename = text("filename", Formatter.safeFilename(record.title)),
                downloadType = DownloadType.from(options.optString("download_type")),
                quality = text("quality", "best"),
                fileFormat = if (kind == MediaKind.ANIMATED_GIF) "gif" else text("file_format", "mp4"),
                gifCompressionEnabled = options.optBoolean("gif_compression_enabled", false),
                gifTargetBytes = options.optLong("gif_target_bytes", 10L * 1024 * 1024).coerceAtLeast(1024 * 1024),
                mediaKind = kind,
                downloadBackend = DownloadBackend.from(options.optString("download_backend"), record.site, kind),
                gallerySelection = GallerySelection.from(options.optString("gallery_selection")),
                selectedIndices = options.itemIndices("selected_indices"),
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

    private fun deleteContent(ref: String) {
        val uri = Uri.parse(ref)
        val resolver = context.contentResolver
        try {
            // A collection URI must never become an unqualified MediaStore delete.
            if (uri.authority == "media") require(uri.lastPathSegment?.toLongOrNull() != null)
            val deleted = if (DocumentsContract.isDocumentUri(context, uri)) {
                check(resolver.getType(uri) != DocumentsContract.Document.MIME_TYPE_DIR) { "无法删除目录" }
                DocumentsContract.deleteDocument(resolver, uri)
            } else resolver.delete(uri, null, null) > 0
            check(deleted || contentExists(uri) == false) { "文件删除失败，历史记录已保留" }
        } catch (_: FileNotFoundException) {
            // Already removed by another app.
        } catch (_: SecurityException) {
            check(contentExists(uri) == false) { "没有文件删除权限，历史记录已保留" }
        }
    }

    suspend fun deleteHistory(record: HistoryRecord, withFiles: Boolean, confirmed: List<String>? = null) {
        val live = SuApp.queueManager.task(record.taskId)
        require(!withFiles || live == null || live.status in TaskStatus.TERMINAL) { "任务正在使用文件，暂时不能删除" }
        if (withFiles) withContext(Dispatchers.IO) {
            val plan = historyFilePlan(record)
            if (confirmed == null) {
                plan.delete(::deleteContent)
            } else {
                val approved = confirmed.toSet()
                val remaining = plan.refs.filter { it !in approved }
                check(remaining.all { it.startsWith("content://") && contentExists(Uri.parse(it)) == false }) {
                    "文件列表已变化，请刷新后重新确认"
                }
                plan.copy(refs = plan.refs.filter { it in approved }).delete(::deleteContent)
            }
        }
        SuApp.historyDb.deleteByTaskId(record.taskId)
    }
}
