package com.su.downloader.engine

import android.content.Context
import android.os.Environment
import com.su.downloader.data.ConfigStore
import com.su.downloader.data.CookieStore
import com.su.downloader.data.HistoryDb
import com.su.downloader.data.PendingTasks
import com.su.downloader.data.model.AppConfig
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.SiteDirectories
import com.su.downloader.data.model.TaskStatus
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

    /**
     * 分流下载的阶段聚合:视频流下完再下音频流时,单流进度会从 100% 跳回 0%。
     * 记录已完成阶段的字节数,把当前阶段折算进来,得到只升不降的总进度(对齐 Win 版观感)。
     */
    private class PhaseTracker {
        var completedBytes = 0L
        var lastPercent = 0f
        var phaseTotal = 0L
    }

    private val phaseTrackers = ConcurrentHashMap<String, PhaseTracker>()
    private var persistJob: Job? = null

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

    // ---------- 公共操作(投递到单线程调度器执行) ----------

    fun addTask(task: DownloadTask) {
        scope.launch {
            _tasks.value = _tasks.value + task
            persistSoon()
            schedule()
        }
    }

    fun pause(taskId: String) {
        scope.launch {
            val t = task(taskId) ?: return@launch
            if (t.status == TaskStatus.STARTING || t.status == TaskStatus.DOWNLOADING) {
                // 只置意图并杀进程,状态保持"下载中"直到进程退出落为"已暂停",
                // 避免用户点暂停却看到"正在取消"的误导
                pauseIntents.add(taskId)
                runCatching { YoutubeDL.getInstance().destroyProcessById(processIdOf(taskId)) }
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
                    historyDb.addRecord(cancelled, "", now())
                    persistSoon()
                }
                // 暂停中没有存活进程,直接终态并清理残留分片
                t.status == TaskStatus.PAUSED -> {
                    withContext(Dispatchers.IO) { YdlEngine.cleanupTaskArtifacts(t, keepPartial = false) }
                    val cancelled = t.copy(status = TaskStatus.CANCELLED, speed = 0L, eta = -1)
                    updateRaw(taskId) { cancelled }
                    historyDb.addRecord(cancelled, "", now())
                    persistSoon()
                }
                t.status in setOf(TaskStatus.STARTING, TaskStatus.DOWNLOADING, TaskStatus.PROCESSING) ||
                    t.status == TaskStatus.CANCELLING -> {
                    cancelIntents.add(taskId)
                    updateRaw(taskId) { it.copy(status = TaskStatus.CANCELLING) }
                    runCatching { YoutubeDL.getInstance().destroyProcessById(processIdOf(taskId)) }
                    persistSoon()
                }
            }
        }
    }

    fun retry(taskId: String) {
        scope.launch {
            val t = task(taskId) ?: return@launch
            if (t.status !in setOf(TaskStatus.FAILED, TaskStatus.CANCELLED, TaskStatus.COMPLETED)) return@launch
            updateRaw(taskId) {
                it.copy(
                    status = TaskStatus.QUEUED, progress = 0f, speed = 0L, eta = -1,
                    downloadedBytes = 0L, totalBytes = 0L, resultPath = "", error = "",
                    createdAt = now(),
                )
            }
            persistSoon()
            schedule()
        }
    }

    fun remove(taskId: String) {
        scope.launch {
            val t = task(taskId) ?: return@launch
            if (t.status in setOf(TaskStatus.STARTING, TaskStatus.DOWNLOADING, TaskStatus.PROCESSING) ||
                t.status == TaskStatus.CANCELLING
            ) {
                removeAfterStop.add(taskId)
                cancelIntents.add(taskId)
                runCatching { YoutubeDL.getInstance().destroyProcessById(processIdOf(taskId)) }
            } else {
                // 排队/暂停/终态:直接移除并清理残留分片
                withContext(Dispatchers.IO) { YdlEngine.cleanupTaskArtifacts(t, keepPartial = t.status == TaskStatus.COMPLETED) }
                _tasks.value = _tasks.value.filterNot { it.taskId == taskId }
                historyDb.deleteByTaskId(taskId)
                persistSoon()
            }
        }
    }

    suspend fun persistNow() = PendingTasks.save(context, _tasks.value)

    private fun persistSoon() {
        persistJob?.cancel()
        persistJob = scope.launch {
            delay(400)
            PendingTasks.save(context, _tasks.value)
        }
    }

    private fun now(): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date())

    // ---------- 调度(仅由 qDispatcher 调用) ----------

    private fun schedule() {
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
        val base = if (config.usePublicStorage && Environment.isExternalStorageManager()) {
            Environment.getExternalStorageDirectory()
        } else {
            context.getExternalFilesDir(null) ?: context.filesDir
        }
        return File(base, task.outputDir)
    }

    /** 与桌面版 _ensure_unique_filename 一致:存在同名文件时追加 (n) */
    private fun ensureUniqueFilename(dir: File, base: String, selfId: String): String {
        val taken = { name: String ->
            dir.listFiles()?.any { it.nameWithoutExtension.startsWith(name) } == true ||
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
                val freshName = if (t.downloadedBytes == 0L && t.progress == 0f) {
                    ensureUniqueFilename(dir, t.filename, taskId)
                } else t.filename
                mutate { it.copy(outputDir = dir.absolutePath, filename = freshName) }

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

                val request = YdlEngine.buildDownloadRequest(t, config, cookieFileFor(), tempDir)
                val pid = processIdOf(taskId)
                // 记录下载前目录快照:命名模板无法预知结果文件名,用差集定位
                val filesBefore = withContext(Dispatchers.IO) {
                    dir.listFiles()?.mapNotNull { it.absolutePath }?.toSet() ?: emptySet()
                }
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
                            val processing = YdlEngine.isProcessingLine(line)
                            val now = System.currentTimeMillis()
                            val last = lastProgressAt[taskId] ?: 0L
                            if (!processing && now - last < 120) return@execute
                            lastProgressAt[taskId] = now
                            scope.launch { handleProgress(taskId, progress, eta, line) }
                        }
                    }
                } finally {
                    watchdog?.cancel()
                }

                // 下载成功
                val cur = _tasks.value.firstOrNull { it.taskId == taskId } ?: t
                val result = withContext(Dispatchers.IO) { YdlEngine.findResultFile(cur, filesBefore) }
                val finished = cur.copy(
                    status = TaskStatus.COMPLETED,
                    progress = 100f, speed = 0L, eta = -1,
                    totalBytes = result?.length() ?: cur.totalBytes,
                    resultPath = result?.absolutePath ?: "",
                )
                updateRaw(taskId) { finished }
                withContext(Dispatchers.IO) { tempDir.deleteRecursively() }
                historyDb.addRecord(finished, finished.resultPath, now())
            } catch (c: com.yausername.youtubedl_android.YoutubeDL.CanceledException) {
                when {
                    // 看门狗超时:按失败处理并释放槽位
                    timeoutKills.remove(taskId) -> {
                        val cur = t.copy(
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
                        withContext(Dispatchers.IO) { YdlEngine.cleanupTaskArtifacts(t, keepPartial = false) }
                        val cur = t.copy(status = TaskStatus.CANCELLED, speed = 0L, eta = -1)
                        updateRaw(taskId) { cur }
                        historyDb.addRecord(cur, "", now())
                    }
                }
            } catch (e: Exception) {
                val message = if (e is com.yausername.youtubedl_android.YoutubeDL.CanceledException) "下载已中止"
                else YdlEngine.cleanError(e.message)
                val cur = t.copy(status = TaskStatus.FAILED, error = message, speed = 0L, eta = -1)
                updateRaw(taskId) { cur }
                historyDb.addRecord(cur, "", now())
            } finally {
                pauseIntents.remove(taskId)
                cancelIntents.remove(taskId)
                timeoutKills.remove(taskId)
                lastProgressAt.remove(taskId)
                lastLineAt.remove(taskId)
                phaseTrackers.remove(taskId)
                activeJobs.remove(taskId)
                if (removeAfterStop.remove(taskId)) {
                    _tasks.value = _tasks.value.filterNot { it.taskId == taskId }
                    historyDb.deleteByTaskId(taskId)
                }
                persistSoon()
                schedule()
            }
        }
        activeJobs[taskId] = job
    }

    /** 进度落库(仅由 qDispatcher 调用);多阶段(视频流/音频流/分段)按字节聚合 */
    private fun handleProgress(taskId: String, progress: Float, etaSec: Long, line: String) {
        if (pauseIntents.contains(taskId) || cancelIntents.contains(taskId)) return
        val current = _tasks.value.firstOrNull { it.taskId == taskId } ?: return
        if (YdlEngine.isProcessingLine(line)) {
            updateRaw(taskId) {
                it.copy(status = TaskStatus.PROCESSING, progress = 100f, speed = 0L, eta = -1)
            }
            return
        }
        val parsed = YdlEngine.parseProgressLine(line) ?: return
        val tr = phaseTrackers.getOrPut(taskId) { PhaseTracker() }

        // 百分比骤降 → 进入了新的下载阶段(上一阶段视作完成)
        if (progress < tr.lastPercent - 5f && tr.phaseTotal > 0) {
            tr.completedBytes += tr.phaseTotal
            tr.phaseTotal = 0L
        }
        tr.lastPercent = progress
        if (parsed.totalBytes > 0) tr.phaseTotal = parsed.totalBytes

        val phaseDownloaded = (tr.phaseTotal * progress / 100.0).toLong()
        val aggregateDownloaded = tr.completedBytes + phaseDownloaded
        val aggregateTotal = tr.completedBytes + tr.phaseTotal
        val speed = if (parsed.speed > 0) parsed.speed else current.speed
        val aggregateEta = if (aggregateTotal > aggregateDownloaded && speed > 0) {
            ((aggregateTotal - aggregateDownloaded) / speed).toInt()
        } else if (etaSec >= 0) etaSec.toInt() else -1
        val aggregateProgress = if (aggregateTotal > 0) {
            (aggregateDownloaded * 100.0 / aggregateTotal).toFloat().coerceIn(0f, 100f)
        } else progress.coerceIn(0f, 100f)

        // 值没有实质变化就跳过,减少无意义的列表重组(滚动/封面不抖)
        val progressJump = kotlin.math.abs(aggregateProgress - current.progress)
        if (current.status == TaskStatus.DOWNLOADING &&
            progressJump < 0.15f &&
            speed == current.speed &&
            aggregateEta == current.eta &&
            aggregateTotal == current.totalBytes
        ) return

        updateRaw(taskId) {
            it.copy(
                status = TaskStatus.DOWNLOADING,
                progress = aggregateProgress,
                eta = aggregateEta,
                downloadedBytes = aggregateDownloaded,
                totalBytes = aggregateTotal,
                speed = speed,
            )
        }
    }
}
