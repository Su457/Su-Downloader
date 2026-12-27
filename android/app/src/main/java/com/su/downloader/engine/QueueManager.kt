package com.su.downloader.engine

import android.content.Context
import com.su.downloader.data.ConfigStore
import com.su.downloader.data.markFirstDownload
import com.su.downloader.data.CookieStore
import com.su.downloader.data.HistoryDb
import com.su.downloader.data.PendingTasks
import com.su.downloader.data.model.AppConfig
import com.su.downloader.data.model.DownloadBackend
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.Formatter
import com.su.downloader.data.model.MediaKind
import com.su.downloader.platform.DiagnosticReport
import com.su.downloader.platform.isAssociatedSubtitle
import com.su.downloader.service.DownloadService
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
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal fun DownloadTask.forRetry(onlyFailed: Boolean, now: String): DownloadTask {
    require(!onlyFailed || (failedIndices.isNotEmpty() && status in setOf(TaskStatus.FAILED, TaskStatus.COMPLETED)))
    // A separate record keeps previously published files accessible, even if this attempt is cancelled.
    val separate = onlyFailed && status == TaskStatus.COMPLETED
    return copy(
        taskId = if (separate) UUID.randomUUID().toString().replace("-", "") else taskId,
        selectedIndices = if (onlyFailed) failedIndices.distinct().sorted() else selectedIndices,
        failedIndices = emptyList(),
        status = TaskStatus.QUEUED, pausedBySystem = false, progress = 0f, speed = 0L, eta = -1,
        downloadedBytes = 0L, totalBytes = 0L, resultPath = "", error = "", stageNote = "",
        filenameAllocated = status == TaskStatus.FAILED && filenameAllocated,
        conflictAction = if (separate) "rename" else conflictAction,
        outputFiles = emptyList(), outputFolderUri = "", resultFileCount = 0,
        createdAt = now,
    )
}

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
    private val network: StateFlow<NetworkState> = MutableStateFlow(NetworkState()),
) {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val qDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + qDispatcher)

    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks = _tasks.asStateFlow()

    @Volatile var config: AppConfig = AppConfig()
        private set

    private val publisher = StoragePublisher(context)
    private val publishing = mutableSetOf<String>()
    private var exporting = false
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val systemPauseIntents = ConcurrentHashMap.newKeySet<String>()
    private val pauseIntents = ConcurrentHashMap.newKeySet<String>()
    private val networkPausedTasks = ConcurrentHashMap.newKeySet<String>()
    private var waitingForForeground = false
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
        val files: List<File>,
        val totalBytes: Long,
        val fileCount: Int,
        val imageCount: Int,
        val videoCount: Int,
        val gifCount: Int? = null,
        val failedIndices: List<Int>,
        val stageNote: String = "",
    )

    private val phaseTrackers = ConcurrentHashMap<String, PhaseTracker>()
    @Volatile private var persistenceReady = false
    @Volatile private var schedulingEnabled = false
    private var persistJob: Job? = null
    private var lastProgressPersistAt = 0L

    init {
        scope.launch {
            combine(configStore.config, network) { cfg, _ -> cfg }.collect { cfg ->
                config = cfg
                schedule()
            }
        }
    }

    /** 队列是否仍有占用前台服务的活动任务(暂停中的任务不需要前台服务保活) */
    val hasActiveWork: Boolean
        get() = _tasks.value.any(::needsForeground)

    fun needsForeground(task: DownloadTask): Boolean = when (task.status) {
        TaskStatus.QUEUED -> task.stageNote.isEmpty() && NetworkPolicy.canDownload(config, network.value)
        TaskStatus.STARTING, TaskStatus.DOWNLOADING, TaskStatus.PROCESSING, TaskStatus.CANCELLING -> true
        else -> false
    }

    fun onAppResumed() {
        scope.launch {
            if (waitingForForeground) {
                waitingForForeground = false
                schedule()
            }
        }
    }

    fun task(taskId: String): DownloadTask? = _tasks.value.firstOrNull { it.taskId == taskId }

    private fun stopActiveTask(task: DownloadTask) {
        // The publisher checks cancellation between writes and rolls back reservations itself.
        if (task.taskId in publishing || task.taskId !in phaseTrackers.keys) return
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
        scope.launch { addTaskAndWait(task) }
    }

    suspend fun addTaskAndWait(task: DownloadTask) = withContext(NonCancellable + qDispatcher) {
        _tasks.value = _tasks.value + task
        persistSoon()
        schedule()
        // Guide state must never turn an accepted task into a submission failure.
        if (!config.onboardingCompleted) {
            runCatching { configStore.update(::markFirstDownload) }
        }
        Unit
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
            if (networkPausedTasks.remove(taskId)) {
                updateRaw(taskId) { it.copy(stageNote = "") }
                persistSoon()
            }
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

    fun pauseAll(includeProcessing: Boolean = false, systemRestriction: Boolean = false) {
        scope.launch {
            // Stop queued work first so a released slot cannot start another download.
            _tasks.value = _tasks.value.map {
                when {
                    it.status == TaskStatus.QUEUED -> it.copy(status = TaskStatus.PAUSED, stageNote = "", pausedBySystem = systemRestriction)
                    it.taskId in networkPausedTasks -> it.copy(stageNote = "")
                    else -> it
                }
            }
            networkPausedTasks.clear()
            waitingForForeground = false
            for (task in _tasks.value) {
                if (task.status == TaskStatus.STARTING || task.status == TaskStatus.DOWNLOADING ||
                    (includeProcessing && task.status == TaskStatus.PROCESSING)
                ) {
                    if (systemRestriction) systemPauseIntents.add(task.taskId)
                    pauseIntents.add(task.taskId)
                    stopActiveTask(task)
                }
            }
            persistSoon()
        }
    }

    fun resume(taskId: String) {
        scope.launch {
            networkPausedTasks.remove(taskId)
            val t = task(taskId) ?: return@launch
            if (t.status == TaskStatus.PAUSED) {
                updateRaw(taskId) { it.copy(status = TaskStatus.QUEUED, stageNote = "", pausedBySystem = false) }
                persistSoon()
                schedule()
            }
        }
    }

    fun cancel(taskId: String) {
        scope.launch {
            networkPausedTasks.remove(taskId)
            val t = task(taskId) ?: return@launch
            when {
                t.status == TaskStatus.QUEUED -> {
                    cleanStage(t)
                    val cancelled = t.copy(status = TaskStatus.CANCELLED)
                    updateRaw(taskId) { cancelled }
                    phaseTrackers.remove(taskId)
                    recordHistory(cancelled)
                    persistSoon()
                }
                // 暂停中没有存活进程,直接终态并清理残留分片
                t.status == TaskStatus.PAUSED -> {
                    if (t.filenameAllocated) YdlEngine.cleanupTaskArtifacts(t, keepPartial = false)
                    cleanStage(t)
                    val cancelled = t.copy(status = TaskStatus.CANCELLED, speed = 0L, eta = -1)
                    updateRaw(taskId) { cancelled }
                    phaseTrackers.remove(taskId)
                    recordHistory(cancelled)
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

    fun retry(taskId: String) = requeue(taskId, onlyFailed = false)

    fun retryFailedItems(taskId: String) = requeue(taskId, onlyFailed = true)

    private fun requeue(taskId: String, onlyFailed: Boolean) {
        scope.launch {
            val t = task(taskId) ?: return@launch
            if (t.status !in setOf(TaskStatus.FAILED, TaskStatus.CANCELLED, TaskStatus.COMPLETED)) return@launch
            if (onlyFailed && (t.failedIndices.isEmpty() || t.status == TaskStatus.CANCELLED)) return@launch
            phaseTrackers.remove(taskId)
            updateRaw(taskId) { it.forRetry(onlyFailed, now()) }
            persistSoon()
            schedule()
        }
    }

    fun removeFromQueue(taskId: String) {
        scope.launch {
            networkPausedTasks.remove(taskId)
            val t = task(taskId) ?: return@launch
            if (t.status in setOf(TaskStatus.STARTING, TaskStatus.DOWNLOADING, TaskStatus.PROCESSING) ||
                t.status == TaskStatus.CANCELLING
            ) {
                removeAfterStop.add(taskId)
                cancelIntents.add(taskId)
                stopActiveTask(t)
            } else {
                // 排队/暂停/终态:直接移除并清理残留分片
                if (t.filenameAllocated) YdlEngine.cleanupTaskArtifacts(t, keepPartial = t.status == TaskStatus.COMPLETED)
                cleanStage(t)
                _tasks.value = _tasks.value.filterNot { it.taskId == taskId }
                phaseTrackers.remove(taskId)
                persistSoon()
            }
        }
    }

    private val maintenance = StorageMaintenance(context, historyDb)

    suspend fun storageStats() = withContext(Dispatchers.IO) { maintenance.stats() }

    suspend fun cleanTempFiles() = withContext(qDispatcher) {
        check(persistenceReady && !exporting) { "正在恢复或导出文件，请稍后再试" }
        // Keep the snapshot and deletion in the same queue turn. No new task can start in between.
        maintenance.clean(_tasks.value.mapTo(hashSetOf()) { it.taskId })
    }

    suspend fun exportPrivateDownloads() = withContext(qDispatcher) {
        check(persistenceReady && !exporting) { "正在恢复或导出文件，请稍后再试" }
        exporting = true
        val moved = mutableMapOf<String, Pair<String, List<String>>>()
        val protectedTasks = _tasks.value.filter {
            it.status in TaskStatus.RUNNING || it.status == TaskStatus.FAILED
        }
        val settings = config
        try {
            withContext(NonCancellable + Dispatchers.IO) { maintenance.export(settings, protectedTasks, moved) }
        } finally {
            _tasks.value = _tasks.value.map { task ->
                val output = moved[task.resultPath]
                if (task.status != TaskStatus.COMPLETED || output == null) task
                else task.copy(resultPath = output.first, outputFiles = output.second, outputFolderUri = "")
            }
            exporting = false
            schedule()
        }
    }

    // Process shutdown may still be in flight when Android asks us to stop.
    private fun pendingSnapshot() = _tasks.value.map {
        // Restore automatic waits through the normal startup policy gate, never as manual pauses.
        if (config.autoResumeOnNetwork && it.taskId in networkPausedTasks &&
            it.status in TaskStatus.ACTIVE && it.taskId !in cancelIntents)
            it.copy(status = TaskStatus.QUEUED, speed = 0L, eta = -1)
        else if (it.status in TaskStatus.ACTIVE && it.taskId in pauseIntents && it.taskId !in cancelIntents)
            it.copy(status = TaskStatus.PAUSED, speed = 0L, eta = -1, pausedBySystem = it.taskId in systemPauseIntents)
        else it
    }

    suspend fun persistNow(): Unit = withContext(qDispatcher) {
        if (persistenceReady) PendingTasks.save(context, ::pendingSnapshot)
    }

    private fun persistSoon() {
        if (!persistenceReady) return
        persistJob?.cancel()
        persistJob = scope.launch {
            delay(400)
            PendingTasks.save(context, ::pendingSnapshot)
        }
    }

    /** 下载过程中每 2 秒保存最新断点；不会因高频进度回调反复取消而永远不落盘。 */
    private fun persistProgressMaybe() {
        if (!persistenceReady) return
        val now = System.currentTimeMillis()
        if (now - lastProgressPersistAt < 2_000L || persistJob?.isActive == true) return
        lastProgressPersistAt = now
        persistJob = scope.launch { PendingTasks.save(context, ::pendingSnapshot) }
    }

    private fun now(): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date())

    // ---------- 调度(仅由 qDispatcher 调用) ----------

    private fun waitForNetwork(reason: String) {
        waitingForForeground = false
        _tasks.value = _tasks.value.map { task ->
            val id = task.taskId
            if ((task.status == TaskStatus.STARTING || task.status == TaskStatus.DOWNLOADING) &&
                id !in publishing && id !in cancelIntents && pauseIntents.add(id)
            ) {
                networkPausedTasks.add(id)
                stopActiveTask(task)
            }
            if (task.status == TaskStatus.QUEUED || id in networkPausedTasks)
                task.copy(stageNote = reason)
            else task
        }
        persistSoon()
    }

    // Also called after a worker exits. Connectivity can recover before its pause completes.
    private fun releaseNetworkWaits() {
        if (networkPausedTasks.isEmpty() && _tasks.value.none {
                it.status == TaskStatus.QUEUED && it.stageNote.isNotEmpty()
            }) {
            waitingForForeground = false
            return
        }
        var changed = false
        var needsStart = false
        val released = _tasks.value.map { task ->
            when {
                task.status == TaskStatus.PAUSED && networkPausedTasks.remove(task.taskId) -> {
                    changed = true
                    if (config.autoResumeOnNetwork) {
                        needsStart = true
                        task.copy(status = TaskStatus.QUEUED, stageNote = "")
                    } else task.copy(stageNote = "")
                }
                task.status == TaskStatus.QUEUED && task.stageNote.isNotEmpty() -> {
                    needsStart = true
                    task.copy(stageNote = "")
                }
                else -> task
            }
        }
        if (!waitingForForeground) _tasks.value = released
        if (needsStart && !waitingForForeground) {
            try {
                DownloadService.start(context)
            } catch (_: IllegalStateException) {
                waitingForForeground = true
                DownloadService.notifyNetworkRecovered(context)
            }
        }
        if (waitingForForeground) {
            _tasks.value = released.map {
                if (it.status == TaskStatus.QUEUED) it.copy(stageNote = "网络已恢复，点击继续下载") else it
            }
        }
        if (changed) persistSoon()
    }

    private fun schedule() {
        if (!schedulingEnabled) return
        val state = network.value
        if (!NetworkPolicy.canDownload(config, state)) {
            waitForNetwork(NetworkPolicy.blockReason(config, state))
            return
        }
        releaseNetworkWaits()
        if (waitingForForeground || exporting) return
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

    private val privateRoot get() = context.getExternalFilesDir(null) ?: context.filesDir

    private fun stage(taskId: String): File {
        require(taskId.matches(Regex("[A-Za-z0-9_-]+"))) { "无效的任务编号" }
        return File(privateRoot, ".staging/$taskId")
    }

    private fun cleanStage(task: DownloadTask) {
        if (task.storageMode == "public" || task.storageMode == "custom") {
            if (!task.taskId.matches(Regex("[A-Za-z0-9_-]+"))) return
            resolveOutputDir(task).deleteRecursively()
        }
    }

    private fun resolveOutputDir(task: DownloadTask): File {
        if (task.storageMode != "private") {
            val previous = File(task.outputDir)
            if (task.filenameAllocated && previous.isAbsolute && previous.parentFile?.name == ".staging" &&
                previous.name == task.taskId && previous.parentFile?.parentFile == context.filesDir) return previous
            return stage(task.taskId)
        }
        val root = privateRoot.canonicalFile
        val dir = if (task.outputDir.startsWith("/")) File(task.outputDir) else File(root, task.outputDir)
        val resolved = dir.canonicalFile
        require(resolved == root || resolved.path.startsWith(root.path + File.separator)) { "请使用应用目录内的相对路径" }
        require(resolved.relativeTo(root).path.split('/').none { it == ".staging" || it == ".su-downloader" })
        return resolved
    }

    private suspend fun finishFiles(task: DownloadTask, files: List<File>): DownloadTask {
        val id = task.taskId
        if (id in pauseIntents || id in cancelIntents) throw CancellationException()
        if (task.storageMode == "private") return task.copy(outputFiles = files.map { it.absolutePath })
        publishing.add(id)
        updateRaw(id) { it.copy(status = TaskStatus.PROCESSING, speed = 0, eta = -1, stageNote = "保存文件") }
        try {
            val collection = task.downloadBackend.isCollection
            val published = withContext(Dispatchers.IO) {
                publisher.publish(task, files, if (collection) task.filename else "") {
                    id in cancelIntents || id in pauseIntents
                }
            }
            val first = published.firstOrNull()
            val path = when {
                first == null -> ""
                collection -> first.path.substringBeforeLast('/')
                else -> first.path
            }
            return task.copy(
                resultPath = path,
                outputFiles = published.map { it.ref },
                outputFolderUri = first?.folderUri.orEmpty(),
                resultFileCount = published.size,
                stageNote = when {
                    task.failedIndices.isNotEmpty() -> ""
                    published.size < files.size -> "已跳过 ${files.size - published.size} 个同名文件"
                    else -> task.stageNote
                },
            )
        } finally {
            publishing.remove(id)
        }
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

    private fun startInternal(initial: DownloadTask) {
        updateRaw(initial.taskId) { it.copy(status = TaskStatus.STARTING) }

        val taskId = initial.taskId
        val job = scope.launch {
            var t = if (initial.storageMode.isNotEmpty()) initial else initial.copy(
                // An old, allocated private path must continue using its original .part files.
                storageMode = if (initial.outputDir.startsWith(privateRoot.absolutePath + "/")) "private" else config.storageMode,
                customTreeUri = config.customTreeUri, autoClassify = config.autoClassify,
            )
            phaseTrackers.getOrPut(taskId) { PhaseTracker(initial) }
            fun mutate(transform: (DownloadTask) -> DownloadTask) {
                t = transform(t)
                updateRaw(taskId) { t }
            }
            try {
                // 等引擎初始化完成,避免安装后立刻下载时秒失败
                YdlEngine.awaitReady()
                mutate { it.copy(status = TaskStatus.STARTING) }
                if (t.filename.toByteArray(Charsets.UTF_8).size > 180) {
                    mutate { it.copy(filename = Formatter.safeFilename(it.filename)) }
                }
                require(t.filename.isNotBlank() && t.filename !in listOf(".", "..", ".staging", ".su-downloader") && !t.filename.contains('/'))
                val dir = resolveOutputDir(t)
                val tempDir = File(dir, ".su-downloader/$taskId")
                withContext(Dispatchers.IO) {
                    dir.mkdirs()
                    tempDir.mkdirs()
                }
                val freshName = if (t.storageMode == "private" && !t.filenameAllocated && t.conflictAction == "rename") {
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
                if (persistenceReady) runCatching { PendingTasks.save(context, ::pendingSnapshot) }

                // 进程未启动前收到暂停/取消:destroyProcessById 无效,这里直接消化
                if (pauseIntents.remove(taskId) && taskId !in cancelIntents) {
                    mutate { it.copy(status = TaskStatus.PAUSED, speed = 0L, eta = -1) }
                    return@launch
                }
                if (cancelIntents.remove(taskId)) {
                    withContext(Dispatchers.IO) { YdlEngine.cleanupTaskArtifacts(t, keepPartial = false) }
                    mutate { it.copy(status = TaskStatus.CANCELLED, speed = 0L, eta = -1) }
                    recordHistory(t)
                    return@launch
                }

                if (t.downloadBackend.isCollection) {
                    val folder = File(dir, t.filename)
                    withContext(Dispatchers.IO) {
                        folder.mkdirs()
                        if (t.storageMode == "private" && t.conflictAction == "overwrite" && t.progress <= 0f) {
                            if (t.downloadBackend == DownloadBackend.TWITTER_MEDIA) {
                                if (!initial.filenameAllocated) TwitterMedia.clearOutputs(folder, t.selectedIndices)
                            } else {
                                clearGalleryOutputs(folder, t.selectedIndices)
                            }
                        }
                    }
                    mutate { it.copy(status = TaskStatus.DOWNLOADING, resultPath = folder.absolutePath) }
                    val cookieSnapshot = CookieStore.snapshotFor(context, CookieStore.savedFile(context), taskId.take(12))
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
                                    files = gallery.files,
                                    totalBytes = gallery.totalBytes,
                                    fileCount = gallery.fileCount,
                                    failedIndices = gallery.failedIndices,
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
                                    files = media.files,
                                    totalBytes = media.totalBytes,
                                    fileCount = media.fileCount,
                                    failedIndices = media.failedIndices,
                                    imageCount = media.imageCount,
                                    videoCount = 0,
                                    stageNote = buildList {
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
                                    files = twitter.files,
                                    totalBytes = twitter.totalBytes,
                                    fileCount = twitter.fileCount,
                                    failedIndices = twitter.failedIndices,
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
                    val completed = latest.copy(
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
                        failedIndices = result.failedIndices,
                        stageNote = if (result.failedIndices.isEmpty()) result.stageNote else "",
                    )
                    complete(finishFiles(completed, result.files), tempDir)
                    return@launch
                }

                val pid = processIdOf(taskId)
                // 记录下载前目录快照:命名模板无法预知结果文件名,用差集定位
                val filesBefore = withContext(Dispatchers.IO) {
                    dir.listFiles()?.mapNotNull { it.absolutePath }?.toSet() ?: emptySet()
                }
                val cookieSnapshot = CookieStore.snapshotFor(context, CookieStore.savedFile(context), taskId.take(12))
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
                            if (taskId in pauseIntents || taskId in cancelIntents) throw CancellationException()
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
                val files = withContext(Dispatchers.IO) {
                    if (cur.storageMode == "private") {
                        listOfNotNull(result) + dir.listFiles().orEmpty().filter {
                            result != null && isAssociatedSubtitle(result, it)
                        }
                    } else {
                        val extras = dir.listFiles().orEmpty().filter {
                            it != result && it.isFile && !it.name.startsWith(".") &&
                                it.extension.lowercase() !in setOf("part", "ytdl", "tmp") && !it.name.contains(".part.")
                        }
                        listOfNotNull(result) + extras
                    }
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
                val completed = (task(taskId) ?: cur).copy(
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
                complete(finishFiles(completed, files), tempDir)
            } catch (c: CancellationException) {
                val latest = task(taskId) ?: t
                when {
                    pauseIntents.remove(taskId) && taskId !in cancelIntents -> {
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
                        recordHistory(cancelled)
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
                        recordHistory(cur)
                    }
                    pauseIntents.remove(taskId) && taskId !in cancelIntents -> {
                        updateRaw(taskId) { it.copy(status = TaskStatus.PAUSED, speed = 0L, eta = -1) }
                    }
                    else -> {
                        cancelIntents.remove(taskId)
                        val latest = task(taskId) ?: t
                        withContext(Dispatchers.IO) { YdlEngine.cleanupTaskArtifacts(latest, keepPartial = false) }
                        val cur = latest.copy(status = TaskStatus.CANCELLED, speed = 0L, eta = -1)
                        updateRaw(taskId) { cur }
                        recordHistory(cur)
                    }
                }
            } catch (e: Exception) {
                // A disconnected transport may report an I/O error before cancellation propagates.
                val current = task(taskId) ?: t
                if (current.status in setOf(TaskStatus.STARTING, TaskStatus.DOWNLOADING) &&
                    taskId !in cancelIntents && taskId !in pauseIntents &&
                    !NetworkPolicy.canDownload(config, network.value)
                ) {
                    networkPausedTasks.add(taskId)
                }
                if (taskId in networkPausedTasks && taskId !in cancelIntents) {
                    updateRaw(taskId) { it.copy(status = TaskStatus.PAUSED, speed = 0L, eta = -1) }
                    return@launch
                }
                val message = if (e is com.yausername.youtubedl_android.YoutubeDL.CanceledException) "下载已中止"
                else YdlEngine.cleanError(e.message)
                val cur = (task(taskId) ?: t).copy(
                    status = TaskStatus.FAILED, error = message, speed = 0L, eta = -1,
                    failedIndices = (e as? CollectionDownloadException)?.failedIndices.orEmpty(),
                )
                updateRaw(taskId) { cur }
                recordHistory(cur)
            } finally {
                if (taskId in cancelIntents || task(taskId)?.status == TaskStatus.CANCELLED || taskId in removeAfterStop) {
                    cleanStage(t)
                }
                if (systemPauseIntents.remove(taskId) && task(taskId)?.status == TaskStatus.PAUSED) {
                    updateRaw(taskId) { it.copy(pausedBySystem = true) }
                }
                pauseIntents.remove(taskId)
                cancelIntents.remove(taskId)
                timeoutKills.remove(taskId)
                lastProgressAt.remove(taskId)
                lastLineAt.remove(taskId)
                // 暂停后继续会复用同一个聚合器，保留已完成的视频/音频流进度。
                if (task(taskId)?.status != TaskStatus.PAUSED) {
                    phaseTrackers.remove(taskId)
                    networkPausedTasks.remove(taskId)
                }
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

    private suspend fun recordHistory(task: DownloadTask, path: String = "") {
        if (task.status == TaskStatus.FAILED) DiagnosticReport.recordTaskFailure(task.error)
        if (config.saveHistory) historyDb.addRecord(task, path, now())
    }

    private suspend fun complete(task: DownloadTask, tempDir: File) {
        updateRaw(task.taskId) { task }
        recordHistory(task, task.resultPath)
        runCatching { persistNow() }
        withContext(Dispatchers.IO) {
            tempDir.deleteRecursively()
            cleanStage(task)
        }
    }

    /** 进度落库(仅由 qDispatcher 调用);多阶段(字幕/视频流/音频流)按字节聚合 */
    private fun handleProgress(taskId: String, @Suppress("UNUSED_PARAMETER") progress: Float, @Suppress("UNUSED_PARAMETER") etaSec: Long, line: String) {
        if (taskId in publishing || pauseIntents.contains(taskId) || cancelIntents.contains(taskId)) return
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
