package com.su.downloader.data

import android.content.Context
import android.util.AtomicFile
import com.su.downloader.data.model.DownloadBackend
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.DownloadType
import com.su.downloader.data.model.GallerySelection
import com.su.downloader.data.model.MediaKind
import com.su.downloader.data.model.TaskStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 未完成任务持久化,字段与桌面版 PERSISTENT_TASK_FIELDS 对齐,
 * 文件 pending_tasks.json,退出保存、启动恢复。
 */
object PendingTasks {

    internal fun JSONObject.putItemIndices(task: DownloadTask) {
        put("selected_indices", JSONArray(task.selectedIndices.distinct().sorted()))
        put("failed_indices", JSONArray(task.failedIndices.distinct().sorted()))
    }

    internal fun JSONObject.itemIndices(key: String): List<Int> {
        if (!has(key)) return emptyList()
        val array = getJSONArray(key)
        return List(array.length()) { array.getInt(it).also { index -> require(index >= 0) } }
            .distinct().sorted()
    }

    data class RestoreResult(
        val tasks: List<DownloadTask>,
        /** false 表示损坏快照也无法另存保护，此时禁止空队列覆盖原文件。 */
        val canPersist: Boolean,
    )

    private val fileLock = Any()

    private fun file(context: Context): File = File(context.filesDir, "pending_tasks.json")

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

    private fun preserveCorrupt(context: Context, text: String? = null): Boolean = runCatching {
        val target = File(context.filesDir, "pending_tasks.corrupt.json")
        if (text != null) {
            writeAtomically(target, text)
        } else {
            val source = listOf(File(file(context).path + ".bak"), file(context)).firstOrNull { it.isFile }
                ?: return@runCatching false
            source.copyTo(target, overwrite = true)
        }
        true
    }.getOrDefault(false)

    suspend fun save(context: Context, tasks: () -> List<DownloadTask>) = withContext(Dispatchers.IO) {
        synchronized(fileLock) {
            // 在真正持有文件锁后再取最新队列，旧的异步保存不能复活已完成任务。
            val running = tasks().filter { it.status in TaskStatus.RUNNING && it.status != TaskStatus.CANCELLING }
            val atomic = AtomicFile(file(context))
            if (running.isEmpty()) {
                atomic.delete()
                return@synchronized
            }
            val array = JSONArray()
            for (t in running) {
                array.put(JSONObject().apply {
                    put("task_id", t.taskId)
                    put("media_id", t.mediaId)
                    put("output_files", JSONArray(t.outputFiles))
                    put("output_folder_uri", t.outputFolderUri)
                    put("url", t.url)
                    put("title", t.title)
                    put("output_dir", t.outputDir)
                    put("storage_mode", t.storageMode)
                    put("custom_tree_uri", t.customTreeUri)
                    put("auto_classify", t.autoClassify)
                    put("filename", t.filename)
                    put("download_type", t.downloadType.name)
                    put("quality", t.quality)
                    put("best_video_edge", t.bestVideoEdge)
                    put("douyin_fast_result", t.douyinFastResult)
                    put("file_format", t.fileFormat)
                    put("gif_compression_enabled", t.gifCompressionEnabled)
                    put("gif_target_bytes", t.gifTargetBytes)
                    put("subtitle_languages", JSONArray(t.subtitleLanguages))
                    put("subtitle_download", t.subtitleDownload)
                    put("subtitle_embed", t.subtitleEmbed)
                    put("site", t.site)
                    put("thumbnail", t.thumbnail)
                    put("media_kind", t.mediaKind.name)
                    put("download_backend", t.downloadBackend.name)
                    put("gallery_selection", t.gallerySelection.name)
                    putItemIndices(t)
                    put("image_count", t.imageCount)
                    put("video_count", t.videoCount)
                    put("motion_count", t.motionCount)
                    put("gif_count", t.gifCount)
                    if (t.twitterKeys.isNotEmpty()) put("twitter_keys", JSONArray(t.twitterKeys))
                    put("result_file_count", t.resultFileCount)
                    put("conflict_action", t.conflictAction)
                    put("filename_allocated", t.filenameAllocated)
                    put("status", t.status)
                    if (t.status == TaskStatus.PAUSED && t.pausedBySystem) put("paused_by_system", true)
                    put("progress", t.progress.toDouble())
                    put("downloaded_bytes", t.downloadedBytes)
                    put("total_bytes", t.totalBytes)
                    put("created_at", t.createdAt)
                })
            }
            writeAtomically(file(context), array.toString())
        }
    }

    suspend fun restore(context: Context): RestoreResult = withContext(Dispatchers.IO) {
        synchronized(fileLock) {
            val f = file(context)
            if (!f.exists() && !File(f.path + ".bak").exists()) {
                return@synchronized RestoreResult(emptyList(), canPersist = true)
            }
            val restored = mutableListOf<DownloadTask>()
            val source = runCatching {
                AtomicFile(f).openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }
            }.getOrElse {
                return@synchronized RestoreResult(emptyList(), preserveCorrupt(context))
            }
            val array = runCatching { JSONArray(source) }.getOrElse {
                return@synchronized RestoreResult(emptyList(), preserveCorrupt(context, source))
            }
            var hadInvalidEntry = false
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i)
                if (o == null) {
                    hadInvalidEntry = true
                    continue
                }
                val url = o.optString("url")
                val title = o.optString("title")
                val outputDir = o.optString("output_dir")
                val filename = o.optString("filename")
                if (url.isBlank() || title.isBlank() || outputDir.isBlank() || filename.isBlank()) {
                    hadInvalidEntry = true
                    continue
                }
                val langs = mutableListOf<String>()
                val langArray = o.optJSONArray("subtitle_languages")
                if (langArray != null) for (j in 0 until langArray.length()) langs += langArray.optString(j)
                val mediaKind = MediaKind.from(o.optString("media_kind"))
                val site = o.optString("site").ifBlank { "Other" }
                // Never broaden a damaged subset to the empty ("all") preset.
                val selections = runCatching {
                    o.itemIndices("selected_indices") to o.itemIndices("failed_indices")
                }.getOrNull()
                if (selections == null) {
                    hadInvalidEntry = true
                    continue
                }
                restored += DownloadTask(
                    taskId = o.optString("task_id").ifBlank {
                        java.util.UUID.randomUUID().toString().replace("-", "")
                    },
                    url = url,
                    mediaId = o.optString("media_id"),
                    outputFiles = o.optJSONArray("output_files")?.let { refs ->
                        List(refs.length()) { refs.optString(it) }.filter(String::isNotBlank)
                    }.orEmpty(),
                    outputFolderUri = o.optString("output_folder_uri"),
                    title = title,
                    outputDir = outputDir,
                    storageMode = o.optString("storage_mode"),
                    customTreeUri = o.optString("custom_tree_uri"),
                    autoClassify = o.optBoolean("auto_classify", true),
                    filename = filename,
                    downloadType = DownloadType.from(o.optString("download_type")),
                    quality = o.optString("quality").ifBlank { "best" },
                    bestVideoEdge = o.optInt("best_video_edge"),
                    douyinFastResult = o.optBoolean("douyin_fast_result"),
                    fileFormat = o.optString("file_format").ifBlank { "mp4" },
                    gifCompressionEnabled = o.optBoolean("gif_compression_enabled", false),
                    gifTargetBytes = o.optLong(
                        "gif_target_bytes",
                        10L * 1024L * 1024L,
                    ).coerceAtLeast(1024L * 1024L),
                    subtitleLanguages = langs.ifEmpty { listOf("zh-Hans", "en") },
                    subtitleDownload = o.optBoolean("subtitle_download", false),
                    subtitleEmbed = o.optBoolean("subtitle_embed", true),
                    site = site,
                    thumbnail = o.optString("thumbnail"),
                    mediaKind = mediaKind,
                    downloadBackend = DownloadBackend.from(
                        o.optString("download_backend"),
                        site,
                        mediaKind,
                    ),
                    gallerySelection = GallerySelection.from(o.optString("gallery_selection")),
                    selectedIndices = selections.first,
                    failedIndices = selections.second,
                    imageCount = o.optInt("image_count", 0).coerceAtLeast(0),
                    videoCount = o.optInt("video_count", 0).coerceAtLeast(0),
                    motionCount = o.optInt("motion_count", 0).coerceAtLeast(0),
                    gifCount = o.optInt("gif_count", 0).coerceAtLeast(0),
                    twitterKeys = o.optJSONArray("twitter_keys")?.let { keys ->
                        List(keys.length()) { keys.getString(it) }
                    }.orEmpty(),
                    resultFileCount = o.optInt("result_file_count", 0).coerceAtLeast(0),
                    conflictAction = o.optString("conflict_action").ifBlank { "rename" },
                    filenameAllocated = if (o.has("filename_allocated")) {
                        o.optBoolean("filename_allocated")
                    } else if (o.has("status")) {
                        o.optString("status") in setOf(
                            TaskStatus.STARTING,
                            TaskStatus.DOWNLOADING,
                            TaskStatus.PROCESSING,
                            TaskStatus.PAUSED,
                        )
                    } else {
                        // 最旧快照无状态字段：只有发现本任务产物时才视为已分配，绝对目录本身不充分。
                        val dir = File(outputDir)
                        dir.isDirectory && dir.listFiles()?.any { candidate ->
                            val stem = candidate.nameWithoutExtension
                            stem == filename || stem.startsWith("$filename.")
                        } == true
                    },
                    status = if (o.optString("status") == TaskStatus.PAUSED) TaskStatus.PAUSED else TaskStatus.QUEUED,
                    pausedBySystem = o.optString("status") == TaskStatus.PAUSED && o.optBoolean("paused_by_system"),
                    progress = o.optDouble("progress", 0.0).toFloat().coerceIn(0f, 99.5f),
                    downloadedBytes = o.optLong("downloaded_bytes", 0L).coerceAtLeast(0L),
                    totalBytes = o.optLong("total_bytes", 0L).coerceAtLeast(0L),
                    createdAt = o.optString("created_at").ifBlank {
                        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA)
                            .format(java.util.Date())
                    },
                )
            }
            // 不在这里消费文件：队列导入后首次原子保存会替换它，避免恢复与 addTask 之间再次退出而丢任务。
            val canPersist = !hadInvalidEntry || preserveCorrupt(context, source)
            RestoreResult(restored, canPersist)
        }
    }
}
