package com.su.downloader.engine

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import com.su.downloader.data.ConfigStore
import com.su.downloader.data.CookieStore
import com.su.downloader.data.HistoryDb
import com.su.downloader.data.PendingTasks
import com.su.downloader.data.model.AppConfig
import com.su.downloader.data.model.DownloadBackend
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.Formatter
import com.su.downloader.data.model.MediaKind
import com.su.downloader.data.model.SiteDirectories
import com.su.downloader.data.model.TaskStatus
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 协程下载队列:并发槽位、暂停/继续/取消/重试语义与桌面版 queue_manager 一致。
 *
 * 线程模型:所有队列状态(list/intents/activeJobs)只由单线程调度器 [qDispatcher] 触碰,
 * 消除并发调度竞态;yt-dlp 进程本体在 Dispatchers.IO 上运行。
 * 暂停 = 结束 yt-dlp 进程但保留 .part;继续 = 重新入队,由 yt-dlp --continue 断点续传。
 */
class QueueManager(
    private val context: Context,
    private val configStore: ConfigStore,
    val historyDb: HistoryDb,
) {
    private val qDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + qDispatcher)

    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks = _tasks.asStateFlow()

    var config: AppConfig = AppConfig()
        private set

    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val pauseIntents = ConcurrentHashMap.newKeySet<String>()
    private val cancelIntents = ConcurrentHashMap.newKeySet<String>()
    private val removeAfterStop = ConcurrentHashMap.newKeySet<String>()
    private val timeoutKills = ConcurrentHashMap.newKeySet<String>()
    private val lastProgressAt = ConcurrentHashMap<String, Long>()
    private val lastLineAt = ConcurrentHashMap<String, Long>()

    /** 每任务独立的分流进度与字幕结果，暂停后保留，终态/重试时清理。 */
    private class PhaseTracker(task: DownloadTask) {
        val aggregator = ProgressAggregator(task.progress, task.downloadedBytes, task.totalBytes)
        /** 进入最终媒体后处理；之后的缩略图等下载不再改变主进度。 */
        var sawFinalProcessing = false
        /** 只有“Embedding subtitles in ...”才算真正执行了嵌入。 */
        var sawEmbed = false
        var sawNoSubtitles = false
        val subtitlePaths = linkedSetOf<String>()
    }

    private data class CollectionResult(
        val folder: File,
        val totalBytes: Long,
        val fileCount: Int,
        val imageCount: Int,
        val videoCount: Int,
        val gifCount: Int? = null,
        val stageNote: String = "",
    )

    private val phaseTrackers = ConcurrentHashMap<String, PhaseTracker>()
    @Volatile private var persistenceReady = false
    @Volatile private var schedulingEnabled = false
    private var persistJob: Job? = null
    private var lastProgressPersistAt = 0L

    init {
        scope.launch {
            configStore.config.collect { cfg ->
                config = cfg
                schedule()
            }
        }
    }

    /** 队列是否仍有占用前台服务的活动任务(暂停中的任务不需要前台服务保活) */
    val hasActiveWork: Boolean
        get() = _tasks.value.any {
            it.status in setOf(TaskStatus.QUEUED, TaskStatus.STARTING, TaskStatus.DOWNLOADING, TaskStatus.PROCESSING, TaskStatus.CANCELLING)
        }

    fun task(taskId: String): DownloadTask? = _tasks.value.firstOrNull { it.taskId == taskId }

    private fun stopActiveTask(task: DownloadTask) {
        when (task.downloadBackend) {
            DownloadBackend.DOUYIN_GALLERY,
            DownloadBackend.XIAOHONGSHU_MEDIA -> activeJobs[task.taskId]?.cancel()
            DownloadBackend.TWITTER_MEDIA -> {
                activeJobs[task.taskId]?.cancel()
                runCatching { YoutubeDL.getInstance().destroyProcessById(processIdOf(task.taskId)) }
            }
            DownloadBackend.DOUYIN_WEB -> {
                activeJobs[task.taskId]?.cancel()
                runCatching { YoutubeDL.getInstance().destroyProcessById(processIdOf(task.taskId)) }
            }
            DownloadBackend.YTDLP ->
                runCatching { YoutubeDL.getInstance().destroyProcessById(processIdOf(task.taskId)) }
        }
    }

    // ---------- 公共操作(投递到单线程调度器执行) ----------

    fun addTask(task: DownloadTask) {
        scope.launch {
            _tasks.value = _tasks.value + task
            persistSoon()
            schedule()
        }
    }

    /** 启动阶段一次性导入快照，导入完成前任何空队列保存都不得删除尚未读取的文件。 */
    suspend fun restorePending(result: PendingTasks.RestoreResult, initialConfig: AppConfig) = withContext(qDispatcher) {
        config = initialConfig
        val existingIds = _tasks.value.mapTo(hashSetOf()) { it.taskId }
        _tasks.value = result.tasks.filterNot { it.taskId in existingIds } + _tasks.value
        persistenceReady = result.canPersist
        if (persistenceReady) {
            runCatching { PendingTasks.save(context) { _tasks.value } }
        }
    }

    /** 配置、引擎与自动更新全部就绪后再放行，恢复任务不会抢跑或与 yt-dlp 更新并发。 */
    suspend fun enableScheduling() = withContext(qDispatcher) {
        schedulingEnabled = true
        schedule()
    }

    fun pause(taskId: String) {
        scope.launch {
            val t = task(taskId) ?: return@launch
            if (t.status == TaskStatus.STARTING || t.status == TaskStatus.DOWNLOADING) {
                // 只置意图并杀进程,状态保持"下载中"直到进程退出落为"已暂停",
                // 避免用户点暂停却看到"正在取消"的误导
                pauseIntents.add(taskId)
                stopActiveTask(t)
                persistSoon()
            }
        }
    }

    fun pauseAll() {
        _tasks.value
            .filter { it.status == TaskStatus.STARTING || it.status == TaskStatus.DOWNLOADING }
            .forEach { pause(it.taskId) }
    }

    fun resume(taskId: String) {
        scope.launch {
            val t = task(taskId) ?: return@launch
            if (t.status == TaskStatus.PAUSED) {
                updateRaw(taskId) { it.copy(status = TaskStatus.QUEUED) }
                persistSoon()
                schedule()
            }
        }
    }

    fun cancel(taskId: String) {
        scope.launch {
            val t = task(taskId) ?: return@launch
            when {
                t.status == TaskStatus.QUEUED -> {
                    val cancelled = t.copy(status = TaskStatus.CANCELLED)
                    updateRaw(taskId) { cancelled }
                    phaseTrackers.remove(taskId)
                    historyDb.addRecord(cancelled, "", now())
                    persistSoon()
                }
                // 暂停中没有存活进程,直接终态并清理残留分片
                t.status == TaskStatus.PAUSED -> {
                    withContext(Dispatchers.IO) { YdlEngine.cleanupTaskArtifacts(t, keepPartial = false) }
                    val cancelled = t.copy(status = TaskStatus.CANCELLED, speed = 0L, eta = -1)
                    updateRaw(taskId) { cancelled }
                    phaseTrackers.remove(taskId)
                    historyDb.addRecord(cancelled, "", now())
                    persistSoon()
                }
                t.status in setOf(TaskStatus.STARTING, TaskStatus.DOWNLOADING, TaskStatus.PROCESSING) ||
                    t.status == TaskStatus.CANCELLING -> {
                    cancelIntents.add(taskId)
                    updateRaw(taskId) { it.copy(status = TaskStatus.CANCELLING) }
                    stopActiveTask(t)
                    persistSoon()
                }
            }
        }
    }

    fun retry(taskId: String) {
        scope.launch {
            val t = task(taskId) ?: return@launch
            if (t.status !in setOf(TaskStatus.FAILED, TaskStatus.CANCELLED, TaskStatus.COMPLETED)) return@launch
            phaseTrackers.remove(taskId)
            val keepAllocatedName = t.status == TaskStatus.FAILED && t.filenameAllocated
            updateRaw(taskId) {
                it.copy(
                    status = TaskStatus.QUEUED, progress = 0f, speed = 0L, eta = -1,
                    downloadedBytes = 0L, totalBytes = 0L, resultPath = "", error = "",
                    filenameAllocated = keepAllocatedName,
                    createdAt = now(),
                )
            }
            persistSoon()
            schedule()
        }
    }

    fun removeFromQueue(taskId: String) {
        scope.launch {
            val t = task(taskId) ?: return@launch
            if (t.status in setOf(TaskStatus.STARTING, TaskStatus.DOWNLOADING, TaskStatus.PROCESSING) ||
                t.status == TaskStatus.CANCELLING
            ) {
                removeAfterStop.add(taskId)
                cancelIntents.add(taskId)
                stopActiveTask(t)
            } else {
                // 排队/暂停/终态:直接移除并清理残留分片
                withContext(Dispatchers.IO) { YdlEngine.cleanupTaskArtifacts(t, keepPartial = t.status == TaskStatus.COMPLETED) }
                _tasks.value = _tasks.value.filterNot { it.taskId == taskId }
                phaseTrackers.remove(taskId)
                persistSoon()
            }
        }
    }

    suspend fun persistNow() {
        if (persistenceReady) PendingTasks.save(context) { _tasks.value }
    }

    private fun persistSoon() {
        if (!persistenceReady) return
        persistJob?.cancel()
        persistJob = scope.launch {
            delay(400)
            PendingTasks.save(context) { _tasks.value }
        }
    }

    /** 下载过程中每 2 秒保存最新断点；不会因高频进度回调反复取消而永远不落盘。 */
    private fun persistProgressMaybe() {
        if (!persistenceReady) return
        val now = System.currentTimeMillis()
        if (now - lastProgressPersistAt < 2_000L || persistJob?.isActive == true) return
        lastProgressPersistAt = now
        persistJob = scope.launch { PendingTasks.save(context) { _tasks.value } }
    }

    private fun now(): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date())

    // ---------- 调度(仅由 qDispatcher 调用) ----------

    private fun schedule() {
        if (!schedulingEnabled) return
        val occupying = setOf(TaskStatus.STARTING, TaskStatus.DOWNLOADING, TaskStatus.PROCESSING, TaskStatus.CANCELLING)
        val activeCount = _tasks.value.count { it.status in occupying }
        val slots = config.maxConcurrent - activeCount
        if (slots <= 0) return
        _tasks.value
            .filter { it.status == TaskStatus.QUEUED && !activeJobs.containsKey(it.taskId) }
            .take(slots)
            .forEach { startInternal(it) }
    }

    private fun processIdOf(taskId: String) = "su-$taskId"

    private fun updateRaw(taskId: String, transform: (DownloadTask) -> DownloadTask) {
        _tasks.value = _tasks.value.map { if (it.taskId == taskId) transform(it) else it }
    }

    /** 解析输出目录:绝对路径原样;相对路径落在配置的存储基目录下 */
    private fun resolveOutputDir(task: DownloadTask): File {
        if (task.outputDir.startsWith("/")) return File(task.outputDir)
        val base = if (
            config.usePublicStorage && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            Environment.isExternalStorageManager()
        ) {
            Environment.getExternalStorageDirectory()
        } else {
            context.getExternalFilesDir(null) ?: context.filesDir
        }
        return File(base, task.outputDir)
    }

    /** 与桌面版 _ensure_unique_filename 一致:存在同名文件时追加 (n) */
    private fun ensureUniqueFilename(dir: File, base: String, selfId: String): String {
        val taken = { name: String ->
            dir.listFiles()?.any {
                val stem = it.nameWithoutExtension
                it.name == name || stem == name || stem.startsWith("$name.")
            } == true ||
                _tasks.value.any { it.taskId != selfId && it.filename == name && it.status in TaskStatus.RUNNING }
        }
        if (!taken(base)) return base
        var i = 1
        while (taken("$base($i)")) i++
        return "$base($i)"
    }

    /** 共享 cookies.txt(所有站点一个文件,yt-dlp 按域名自动匹配) */
    private fun cookieFileFor(): File? =
        CookieStore.cookieFile(context).takeIf { it.exists() }

    private fun startInternal(initial: DownloadTask) {
        updateRaw(initial.taskId) { it.copy(status = TaskStatus.STARTING) }

        val taskId = initial.taskId
        val job = scope.launch {
            var t = initial
            phaseTrackers.getOrPut(taskId) { PhaseTracker(initial) }
            fun mutate(transform: (DownloadTask) -> DownloadTask) {
                t = transform(t)
                updateRaw(taskId) { t }
            }
            try {
                // 等引擎初始化完成,避免安装后立刻下载时秒失败
                YdlEngine.awaitReady()
                mutate { it.copy(status = TaskStatus.STARTING) }
                val dir = resolveOutputDir(t)
                val tempDir = File(dir, ".su-downloader/$taskId")
                withContext(Dispatchers.IO) {
                    dir.mkdirs()
                    tempDir.mkdirs()
                }
                val freshName = if (!t.filenameAllocated && t.conflictAction == "rename") {
                    ensureUniqueFilename(dir, t.filename, taskId)
                } else t.filename
                mutate {
                    it.copy(
                        outputDir = dir.absolutePath,
                        filename = freshName,
                        filenameAllocated = true,
                    )
                }
                // 字幕下载不计入媒体进度；在启动 yt-dlp 前单独固化名称，0% 退出也能原名续传。
                if (persistenceReady) runCatching { PendingTasks.save(context) { _tasks.value } }

                // 进程未启动前收到暂停/取消:destroyProcessById 无效,这里直接消化
                if (pauseIntents.remove(taskId)) {
                    mutate { it.copy(status = TaskStatus.PAUSED, speed = 0L, eta = -1) }
                    return@launch
                }
                if (cancelIntents.remove(taskId)) {
                    withContext(Dispatchers.IO) { YdlEngine.cleanupTaskArtifacts(t, keepPartial = false) }
                    mutate { it.copy(status = TaskStatus.CANCELLED, speed = 0L, eta = -1) }
                    historyDb.addRecord(t, "", now())
                    return@launch
                }

                if (t.downloadBackend.isCollection) {
                    val folder = File(dir, t.filename)
                    withContext(Dispatchers.IO) {
                        folder.mkdirs()
                        if (t.conflictAction == "overwrite" && t.progress <= 0f) {
                            if (t.downloadBackend == DownloadBackend.TWITTER_MEDIA) {
                                if (!initial.filenameAllocated) TwitterMedia.clearOutputs(folder)
                            } else {
                                val ownedName = Regex("^\\d+(?:_live|_motion|_MP)?\\.[A-Za-z0-9]+(?:\\.part)?$")
                                folder.listFiles()?.forEach { file ->
                                    if (file.isFile && ownedName.matches(file.name)) file.delete()
                                }
                            }
                        }
                    }
                    mutate { it.copy(status = TaskStatus.DOWNLOADING, resultPath = folder.absolutePath) }
                    val cookieSnapshot = withContext(Dispatchers.IO) {
                        CookieStore.createYtdlpSnapshot(
                            cookieFileFor(),
                            File(context.cacheDir, "yt-cookie-snapshots"),
                            taskId.take(12),
                        )
                    }
                    fun updateCollectionProgress(percent: Float, downloaded: Long, total: Long, speed: Long) {
                        updateRaw(taskId) { current ->
                            current.copy(
                                status = TaskStatus.DOWNLOADING,
                                progress = percent.coerceAtMost(99.5f),
                                downloadedBytes = downloaded,
                                totalBytes = total.takeIf { it > 0L } ?: downloaded,
                                speed = speed,
                                eta = -1,
                            )
                        }
                        persistProgressMaybe()
                    }
                    val result = try {
                        when (t.downloadBackend) {
                            DownloadBackend.DOUYIN_GALLERY -> {
                                val gallery = DouyinGallery.download(
                                    context = context,
                                    task = t,
                                    config = config,
                                    cookieFile = cookieSnapshot,
                                    folder = folder,
                                    onComposeProgress = { completed, total ->
                                        updateRaw(taskId) {
                                            it.copy(
                                                status = TaskStatus.PROCESSING,
                                                progress = 99.5f,
                                                speed = 0L,
                                                eta = -1,
                                                stageNote = "合成实况 $completed/$total",
                                            )
                                        }
                                        persistProgressMaybe()
                                    },
                                ) { progress ->
                                    updateCollectionProgress(
                                        progress.completed * 100f / progress.total,
                                        progress.downloadedBytes,
                                        progress.downloadedBytes,
                                        progress.speed,
                                    )
                                }
                                CollectionResult(
                                    folder = gallery.folder,
                                    totalBytes = gallery.totalBytes,
                                    fileCount = gallery.fileCount,
                                    imageCount = gallery.imageCount,
                                    videoCount = 0,
                                    stageNote = when {
                                        gallery.fallbackPairCount > 0 ->
                                            "${gallery.fallbackPairCount} 组实况格式不兼容，已保留原图和视频"
                                        gallery.motionPhotoCount > 0 ->
                                            "已生成 ${gallery.motionPhotoCount} 张实况照片"
                                        else -> ""
                                    },
                                )
                            }
                            DownloadBackend.XIAOHONGSHU_MEDIA -> {
                                val media = XiaohongshuMedia.download(
                                    context = context,
                                    task = t,
                                    config = config,
                                    cookieFile = cookieSnapshot,
                                    folder = folder,
                                    onComposeProgress = { completed, total ->
                                        updateRaw(taskId) {
                                            it.copy(
                                                status = TaskStatus.PROCESSING,
                                                progress = 99.5f,
                                                speed = 0L,
                                                eta = -1,
                                                stageNote = "合成实况 $completed/$total",
                                            )
                                        }
                                        persistProgressMaybe()
                                    },
                                ) { progress ->
                                    updateCollectionProgress(
                                        progress.completed * 100f / progress.total,
                                        progress.downloadedBytes,
                                        progress.downloadedBytes,
                                        progress.speed,
                                    )
                                }
                                CollectionResult(
                                    folder = media.folder,
                                    totalBytes = media.totalBytes,
                                    fileCount = media.fileCount,
                                    imageCount = media.imageCount,
                                    videoCount = 0,
                                    stageNote = buildList {
                                        if (media.failedResourceCount > 0) {
                                            add("${media.failedResourceCount} 个资源失败，其余已保存")
                                        }
                                        if (media.fallbackPairCount > 0) {
                                            add("${media.fallbackPairCount} 组实况格式不兼容，已保留原图和视频")
                                        } else if (media.motionPhotoCount > 0) {
                                            add("已生成 ${media.motionPhotoCount} 张实况照片")
                                        }
                                    }.joinToString("；"),
                                )
                            }
                            DownloadBackend.TWITTER_MEDIA -> {
                                val twitter = TwitterMedia.download(
                                    context = context,
                                    task = t,
                                    config = config,
                                    cookieFile = cookieSnapshot,
                                    folder = folder,
                                    tempDir = tempDir,
                                    processId = processIdOf(taskId),
                                ) { progress ->
                                    updateCollectionProgress(
                                        progress.percent,
                                        progress.downloadedBytes,
                                        progress.totalBytes,
                                        progress.speed,
                                    )
                                }
                                CollectionResult(
                                    folder = twitter.folder,
                                    totalBytes = twitter.totalBytes,
                                    fileCount = twitter.fileCount,
                                    imageCount = twitter.imageCount,
                                    videoCount = twitter.videoCount,
                                    gifCount = twitter.gifCount,
                                )
                            }
                            DownloadBackend.YTDLP,
                            DownloadBackend.DOUYIN_WEB -> error("普通下载不应进入多资源分支")
                        }
                    } finally {
                        withContext(NonCancellable + Dispatchers.IO) { cookieSnapshot?.delete() }
                    }
                    val latest = task(taskId) ?: t
                    val finished = latest.copy(
                        status = TaskStatus.COMPLETED,
                        progress = 100f,
                        speed = 0L,
                        eta = -1,
                        downloadedBytes = result.totalBytes,
                        totalBytes = result.totalBytes,
                        resultPath = result.folder.absolutePath,
                        resultFileCount = result.fileCount,
                        imageCount = result.imageCount,
                        videoCount = result.videoCount,
                        gifCount = result.gifCount ?: latest.gifCount,
                        stageNote = result.stageNote,
                    )
                    updateRaw(taskId) { finished }
                    withContext(Dispatchers.IO) { tempDir.deleteRecursively() }
                    historyDb.addRecord(finished, finished.resultPath, now())
                    return@launch
                }

                val pid = processIdOf(taskId)
                // 记录下载前目录快照:命名模板无法预知结果文件名,用差集定位
                val filesBefore = withContext(Dispatchers.IO) {
                    dir.listFiles()?.mapNotNull { it.absolutePath }?.toSet() ?: emptySet()
                }
                val cookieSnapshot = withContext(Dispatchers.IO) {
                    CookieStore.createYtdlpSnapshot(
                        cookieFileFor(),
                        File(context.cacheDir, "yt-cookie-snapshots"),
                        taskId.take(12),
                    )
                }
                try {
                    val infoJsonFile = if (t.downloadBackend == DownloadBackend.DOUYIN_WEB) {
                        val resolved = DouyinWebResolver.resolve(t.url, config)
                        File(tempDir, "douyin-web-info.json").also { infoFile ->
                            withContext(Dispatchers.IO) {
                                resolved.writeInfoJson(infoFile, t.url, t.quality.toIntOrNull())
                            }
                        }
                    } else null
                    val request = YdlEngine.buildDownloadRequest(
                        t,
                        config,
                        cookieSnapshot,
                        tempDir,
                        infoJsonFile,
                    )
                    lastLineAt[taskId] = System.currentTimeMillis()

                    // 看门狗:开始阶段无进展 / 下载中长时间无输出 → 超时终止,释放并发槽位
                    var watchdog: Job? = null
                    try {
                        watchdog = scope.launch {
                            val startedAt = System.currentTimeMillis()
                            while (isActive) {
                                delay(15_000)
                                val cur = _tasks.value.firstOrNull { it.taskId == taskId } ?: break
                                val now = System.currentTimeMillis()
                                val stalled = when (cur.status) {
                                    TaskStatus.STARTING -> now - startedAt > 120_000
                                    TaskStatus.DOWNLOADING -> now - (lastLineAt[taskId] ?: now) > 180_000
                                    TaskStatus.PROCESSING -> now - (lastLineAt[taskId] ?: now) > 300_000
                                    else -> false
                                }
                                if (stalled) {
                                    timeoutKills.add(taskId)
                                    runCatching { YoutubeDL.getInstance().destroyProcessById(pid) }
                                    break
                                }
                            }
                        }

                        withContext(Dispatchers.IO) {
                            YoutubeDL.getInstance().execute(request, pid) { progress, eta, line ->
                                lastLineAt[taskId] = System.currentTimeMillis()
                                // 回调来自库线程:转投单线程调度器处理,并做节流
                                val boundary = YdlEngine.isProgressBoundaryLine(line)
                                val now = System.currentTimeMillis()
                                val last = lastProgressAt[taskId] ?: 0L
                                if (!boundary && now - last < 120) return@execute
                                lastProgressAt[taskId] = now
                                scope.launch { handleProgress(taskId, progress, eta, line) }
                            }
                        }
                    } finally {
                        watchdog?.cancel()
                    }
                } finally {
                    withContext(NonCancellable + Dispatchers.IO) { cookieSnapshot?.delete() }
                }

                // 下载成功
                val cur = _tasks.value.firstOrNull { it.taskId == taskId } ?: t
                val downloadedResult = withContext(Dispatchers.IO) {
                    YdlEngine.findResultFile(cur, filesBefore)
                }
                val result = if (
                    cur.mediaKind == MediaKind.ANIMATED_GIF &&
                    downloadedResult != null &&
                    !downloadedResult.extension.equals("gif", true)
                ) {
                    mutate {
                        it.copy(
                            status = TaskStatus.PROCESSING,
                            progress = 99.5f,
                            speed = 0L,
                            eta = -1,
                            stageNote = if (cur.gifCompressionEnabled) {
                                "压缩 GIF 动图（目标 ${Formatter.humanBytes(cur.gifTargetBytes)}）"
                            } else {
                                "转换为 GIF 动图"
                            },
                        )
                    }
                    val gif = GifConverter.convert(
                        context,
                        downloadedResult,
                        File(dir, "${cur.filename}.gif"),
                        targetBytes = if (cur.gifCompressionEnabled) cur.gifTargetBytes else 0L,
                    )
                    withContext(Dispatchers.IO) {
                        downloadedResult.delete()
                    }
                    gif
                } else downloadedResult
                result?.takeIf {
                    cur.mediaKind == MediaKind.ANIMATED_GIF &&
                        it.extension.equals("gif", true)
                }?.let { gif ->
                    MediaScannerConnection.scanFile(
                        context,
                        arrayOf(gif.absolutePath),
                        arrayOf("image/gif"),
                        null,
                    )
                }
                // 字幕结论提示:嵌入成功 / 保留了独立字幕文件 / 源视频没有可用字幕
                val subtitleNote = if (YdlEngine.requestsSubtitles(cur)) {
                    val tr = phaseTrackers[taskId]
                    val sidecarLeft = withContext(Dispatchers.IO) {
                        val resultStem = result?.nameWithoutExtension.orEmpty()
                        tr?.subtitlePaths?.any { File(it).isFile } == true ||
                            dir.listFiles()?.any { file ->
                                file.isFile && file.extension.lowercase() in setOf("srt", "vtt", "ass", "ssa", "lrc", "ttml") &&
                                    subtitleSidecarMatches(
                                        stem = file.nameWithoutExtension,
                                        bases = listOf(cur.filename, resultStem).filter { it.isNotBlank() },
                                        languages = cur.subtitleLanguages,
                                        createdThisRun = file.absolutePath !in filesBefore,
                                    )
                            } == true
                    }
                    when {
                        tr?.sawEmbed == true && cur.subtitleDownload && sidecarLeft ->
                            "字幕已嵌入,并保留独立字幕文件"
                        tr?.sawEmbed == true && cur.subtitleDownload ->
                            "字幕已嵌入,但独立字幕文件未保留"
                        tr?.sawEmbed == true -> "字幕已嵌入(播放时可在播放器中开启)"
                        sidecarLeft && cur.subtitleEmbed -> "字幕未嵌入,已保留独立字幕文件"
                        sidecarLeft -> "字幕已保存为独立文件"
                        tr?.sawNoSubtitles == true ->
                            "源视频没有所选字幕(${cur.subtitleLanguages.joinToString("/")})"
                        else -> "未找到可用字幕(${cur.subtitleLanguages.joinToString("/")})"
                    }
                } else ""
                val finished = (task(taskId) ?: cur).copy(
                    status = TaskStatus.COMPLETED,
                    progress = 100f, speed = 0L, eta = -1,
                    totalBytes = result?.length() ?: cur.totalBytes,
                    resultPath = result?.absolutePath ?: "",
                    stageNote = if (cur.mediaKind == MediaKind.ANIMATED_GIF) {
                        when {
                            cur.gifCompressionEnabled &&
                                result != null && result.length() > cur.gifTargetBytes ->
                                "已尽量压缩，未达到 ${Formatter.humanBytes(cur.gifTargetBytes)} 目标"
                            cur.gifCompressionEnabled -> "已压缩为 GIF 动图"
                            else -> "已保存为 GIF 动图"
                        }
                    } else subtitleNote,
                )
                updateRaw(taskId) { finished }
                withContext(Dispatchers.IO) { tempDir.deleteRecursively() }
                historyDb.addRecord(finished, finished.resultPath, now())
            } catch (c: CancellationException) {
                val latest = task(taskId) ?: t
                when {
                    pauseIntents.remove(taskId) -> {
                        updateRaw(taskId) {
                            it.copy(status = TaskStatus.PAUSED, speed = 0L, eta = -1)
                        }
                    }
                    else -> withContext(NonCancellable) {
                        cancelIntents.remove(taskId)
                        withContext(Dispatchers.IO) {
                            YdlEngine.cleanupTaskArtifacts(latest, keepPartial = false)
                        }
                        val cancelled = latest.copy(
                            status = TaskStatus.CANCELLED,
                            speed = 0L,
                            eta = -1,
                        )
                        updateRaw(taskId) { cancelled }
                        historyDb.addRecord(cancelled, "", now())
                    }
                }
            } catch (c: com.yausername.youtubedl_android.YoutubeDL.CanceledException) {
                when {
                    // 看门狗超时:按失败处理并释放槽位
                    timeoutKills.remove(taskId) -> {
                        val cur = (task(taskId) ?: t).copy(
                            status = TaskStatus.FAILED, speed = 0L, eta = -1,
                            error = "下载长时间无进展已中止:站点风控或 yt-dlp 过时。建议到 设置→引擎→检查更新 后重试",
                        )
                        updateRaw(taskId) { cur }
                        historyDb.addRecord(cur, "", now())
                    }
                    pauseIntents.remove(taskId) -> {
                        updateRaw(taskId) { it.copy(status = TaskStatus.PAUSED, speed = 0L, eta = -1) }
                    }
                    else -> {
                        cancelIntents.remove(taskId)
                        val latest = task(taskId) ?: t
                        withContext(Dispatchers.IO) { YdlEngine.cleanupTaskArtifacts(latest, keepPartial = false) }
                        val cur = latest.copy(status = TaskStatus.CANCELLED, speed = 0L, eta = -1)
                        updateRaw(taskId) { cur }
                        historyDb.addRecord(cur, "", now())
                    }
                }
            } catch (e: Exception) {
                val message = if (e is com.yausername.youtubedl_android.YoutubeDL.CanceledException) "下载已中止"
                else YdlEngine.cleanError(e.message)
                val cur = (task(taskId) ?: t).copy(status = TaskStatus.FAILED, error = message, speed = 0L, eta = -1)
                updateRaw(taskId) { cur }
                historyDb.addRecord(cur, "", now())
            } finally {
                pauseIntents.remove(taskId)
                cancelIntents.remove(taskId)
                timeoutKills.remove(taskId)
                lastProgressAt.remove(taskId)
                lastLineAt.remove(taskId)
                // 暂停后继续会复用同一个聚合器，保留已完成的视频/音频流进度。
                if (task(taskId)?.status != TaskStatus.PAUSED) phaseTrackers.remove(taskId)
                activeJobs.remove(taskId)
                if (removeAfterStop.remove(taskId)) {
                    _tasks.value = _tasks.value.filterNot { it.taskId == taskId }
                }
                persistSoon()
                schedule()
            }
        }
        activeJobs[taskId] = job
    }

    /** 进度落库(仅由 qDispatcher 调用);多阶段(字幕/视频流/音频流)按字节聚合 */
    private fun handleProgress(taskId: String, @Suppress("UNUSED_PARAMETER") progress: Float, @Suppress("UNUSED_PARAMETER") etaSec: Long, line: String) {
        if (pauseIntents.contains(taskId) || cancelIntents.contains(taskId)) return
        val current = _tasks.value.firstOrNull { it.taskId == taskId } ?: return
        // 排队任务和任何终态都拒绝晚到回调，避免 FAILED/COMPLETED 被改回下载中。
        if (current.status !in setOf(TaskStatus.STARTING, TaskStatus.DOWNLOADING, TaskStatus.PROCESSING)) return
        val tr = phaseTrackers.getOrPut(taskId) { PhaseTracker(current) }

        ProgressOutputParser.parsePlan(line)?.let {
            tr.aggregator.applyPlan(it)
            return
        }
        ProgressOutputParser.parseDestination(line)?.let { destination ->
            if (ProgressOutputParser.isSubtitleDestination(destination)) {
                tr.subtitlePaths += File(destination).absolutePath
            }
            tr.aggregator.beginDestination(destination)
            return
        }
        ProgressOutputParser.parseSubtitlePath(line)?.let { subtitlePath ->
            tr.subtitlePaths += File(subtitlePath).absolutePath
            return
        }
        if (YdlEngine.isNoSubtitlesLine(line)) tr.sawNoSubtitles = true
        if (YdlEngine.isSubtitleEmbedSuccessLine(line)) tr.sawEmbed = true

        YdlEngine.processingInfo(line)?.let { processing ->
            if (processing.isFinalMediaStage) {
                tr.sawFinalProcessing = true
                tr.aggregator.completeCurrentPhase()
            }
            updateRaw(taskId) {
                if (processing.isFinalMediaStage) {
                    it.copy(
                        status = TaskStatus.PROCESSING,
                        progress = maxOf(it.progress, 99.5f),
                        speed = 0L,
                        eta = -1,
                        stageNote = processing.label,
                    )
                } else {
                    it.copy(stageNote = processing.label)
                }
            }
            persistProgressMaybe()
            return
        }
        // 最终媒体后处理后的缩略图等下载不属于主文件进度。
        if (tr.sawFinalProcessing) return
        val parsed = YdlEngine.parseProgressLine(line) ?: return
        // 不使用 youtubedl-android 的窄正则回调值；Unknown 必须如实显示，不能沿用上一帧。
        val aggregate = tr.aggregator.update(parsed) ?: return

        updateRaw(taskId) {
            it.copy(
                status = TaskStatus.DOWNLOADING,
                progress = aggregate.percent,
                eta = aggregate.etaSeconds,
                downloadedBytes = aggregate.downloadedBytes,
                totalBytes = aggregate.totalBytes,
                speed = aggregate.speed,
                stageNote = "",
            )
        }
        persistProgressMaybe()
    }

    private fun subtitleSidecarMatches(
        stem: String,
        bases: List<String>,
        languages: List<String>,
        createdThisRun: Boolean,
    ): Boolean = bases.any { base ->
        if (stem != base && !stem.startsWith("$base.")) return@any false
        if (createdThisRun || stem == base) return@any true
        val suffix = stem.removePrefix("$base.").lowercase().replace('_', '-')
        languages.any { language ->
            val wanted = language.lowercase().replace('_', '-')
            wanted == "all" || wanted == "*" || suffix == wanted || suffix.startsWith("$wanted.") ||
                runCatching { Regex(wanted, RegexOption.IGNORE_CASE).matches(suffix) }.getOrDefault(false)
        }
    }
}
