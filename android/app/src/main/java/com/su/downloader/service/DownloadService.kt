package com.su.downloader.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.su.downloader.MainActivity
import com.su.downloader.R
import com.su.downloader.SuApp
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.Formatter
import com.su.downloader.data.model.TaskStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

internal fun handleServiceTimeout(
    pause: () -> Unit,
    schedulePersistence: () -> Unit,
    notifyUser: () -> Unit,
    removeForeground: () -> Unit,
    releaseLock: () -> Unit,
    stop: () -> Unit,
) {
    // Notification permission or a system service can be unavailable during teardown.
    try {
        runCatching(pause)
        runCatching(schedulePersistence)
        runCatching(notifyUser)
        runCatching(removeForeground)
        runCatching(releaseLock)
    } finally {
        stop()
    }
}

internal data class ProgressDetails(val name: String, val percent: Int, val speedLabel: String?)

internal fun progressDetails(task: DownloadTask, enabled: Boolean): ProgressDetails? {
    if (!enabled) return null
    val speedLabel = if (task.status == TaskStatus.DOWNLOADING) {
        "${Formatter.humanPercent(task.progress)} · ${Formatter.humanSpeed(task.speed)}"
    } else null
    return ProgressDetails(task.title, task.progress.toInt().coerceIn(0, 100), speedLabel)
}

internal data class ParsingState(
    val active: Boolean = false,
    val autoDownload: Boolean = false,
)

internal class ParseSessionTracker {
    private val sessions = LinkedHashMap<String, Boolean>()

    @Synchronized
    fun begin(token: String, autoDownload: Boolean): ParsingState {
        sessions[token] = autoDownload
        return snapshot()
    }

    @Synchronized
    fun end(token: String): ParsingState {
        sessions.remove(token)
        return snapshot()
    }

    private fun snapshot() = ParsingState(
        active = sessions.isNotEmpty(),
        autoDownload = sessions.values.any { it },
    )
}

/**
 * 前台服务:队列有活动任务时挂常驻进度通知(暂停/取消动作),
 * 任务完成/失败时发独立提醒通知(可打开文件)。
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lastStatuses = mutableMapOf<String, String>()
    private var doneNotificationId = 2000
    private var observing = false
    @Volatile private var showProgress = true
    private var lastNotifAt = 0L
    @Volatile private var latestStartId = 0
    @Volatile private var destroyed = false
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        destroyed = false
        serviceRunning = true
        showProgress = SuApp.queueManager.config.persistentProgress
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        // startForegroundService 后必须立即晋升前台。缓存命中的解析可能在本回调到达前已经完成，
        // 不能再依赖 parsingState，否则系统会以 ForegroundServiceDidNotStartInTime 终止整个进程。
        promoteImmediately(intent)
        if (destroyed) return START_NOT_STICKY
        when (intent?.action) {
            ACTION_PAUSE_ALL -> SuApp.queueManager.pauseAll()
            ACTION_PAUSE_TASK -> intent.getStringExtra(EXTRA_TASK_ID)?.let { SuApp.queueManager.pause(it) }
            ACTION_CANCEL_TASK -> intent.getStringExtra(EXTRA_TASK_ID)?.let { SuApp.queueManager.cancel(it) }
        }

        // startService 可能被多次调用,观察协程只起一组
        if (!observing) {
            observing = true
            scope.launch {
                launch { observeQueue() }
                launch {
                    SuApp.configStore.config.map { it.persistentProgress }.distinctUntilChanged().collect { enabled ->
                        if (enabled != showProgress) {
                            showProgress = enabled
                            if (SuApp.queueManager.hasActiveWork) refreshForeground(force = true)
                        }
                    }
                }
                launch { observeParsing() }
                launch { watchIdle() }
            }
        }
        return START_STICKY
    }

    private suspend fun observeQueue() {
        SuApp.queueManager.tasks.collect { tasks ->
            val active = tasks.filter(SuApp.queueManager::needsForeground)
            val config = SuApp.queueManager.config

            // 完成/失败 → 提醒通知
            tasks.forEach { t ->
                val prev = lastStatuses[t.taskId]
                lastStatuses[t.taskId] = t.status
                if (prev != null && prev != t.status && t.status in TaskStatus.TERMINAL && config.notifyOnComplete) {
                    notifyDone(t)
                }
            }
            tasks.filter { it.status == TaskStatus.PAUSED }.forEach { lastStatuses[it.taskId] = it.status }

            refreshForeground(activeTasks = active)
        }
    }

    private suspend fun observeParsing() {
        parsingState.collectLatest { refreshForeground(force = true) }
    }

    private suspend fun watchIdle() {
        // 队列空闲(全部终态或暂停)时停止前台服务
        while (scope.isActive) {
            delay(1500)
            if (!shouldStayForeground(SuApp.queueManager.hasActiveWork, parsingState.value.active)) {
                // 只停止观察到的这一代启动。检查后若又来了新解析，旧看门狗不能误停新任务。
                val observedStartId = latestStartId
                if (shouldStayForeground(SuApp.queueManager.hasActiveWork, parsingState.value.active) ||
                    observedStartId != latestStartId
                ) continue
                if (stopSelfResult(observedStartId)) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    return
                }
            }
        }
    }

    private fun contentIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** 每个 startForegroundService 命令都先给系统一个合法前台通知，再异步观察真实状态。 */
    private fun promoteImmediately(intent: Intent?) {
        val active = SuApp.queueManager.tasks.value.filter(SuApp.queueManager::needsForeground)
        when {
            active.isNotEmpty() -> updateForeground(active, force = true)
            intent?.action == ACTION_PARSE_BEGIN -> updateParsingForeground(
                autoDownload = intent.getBooleanExtra(EXTRA_AUTO_DOWNLOAD, false),
            )
            parsingState.value.active -> updateParsingForeground()
            else -> updatePreparingForeground()
        }
    }

    private fun servicePending(action: String, taskId: String? = null): PendingIntent =
        PendingIntent.getService(
            this, (action + (taskId ?: "")).hashCode(),
            Intent(this, DownloadService::class.java).apply {
                this.action = action
                taskId?.let { putExtra(EXTRA_TASK_ID, it) }
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun refreshForeground(
        activeTasks: List<DownloadTask>? = null,
        force: Boolean = false,
    ) {
        val active = activeTasks ?: SuApp.queueManager.tasks.value.filter(SuApp.queueManager::needsForeground)
        when {
            active.isNotEmpty() -> updateForeground(active, force)
            parsingState.value.active -> updateParsingForeground()
            else -> stopForegroundWhenIdle()
        }
    }

    /** 解析结束时立即撤销常驻通知，不再等待空闲轮询。 */
    private fun stopForegroundWhenIdle() {
        val observedStartId = latestStartId
        if (shouldStayForeground(SuApp.queueManager.hasActiveWork, parsingState.value.active)) return

        stopForeground(STOP_FOREGROUND_REMOVE)
        releaseWakeLock()
        if (observedStartId == latestStartId &&
            !shouldStayForeground(SuApp.queueManager.hasActiveWork, parsingState.value.active)
        ) {
            stopSelfResult(observedStartId)
        }
    }

    private fun updateParsingForeground(autoDownload: Boolean = parsingState.value.autoDownload) {
        val notification = NotificationCompat.Builder(this, SuApp.CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("正在解析视频信息…")
            .setContentText(
                if (autoDownload) "解析完成后将自动开始下载"
                else "解析完成后可继续选择下载内容",
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent())
            .setProgress(0, 0, true)
            .build()
        startAsForeground(notification)
    }

    private fun updatePreparingForeground() {
        val notification = NotificationCompat.Builder(this, SuApp.CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("正在准备任务…")
            .setContentText("即将开始解析或下载")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent())
            .setProgress(0, 0, true)
            .build()
        startAsForeground(notification)
    }

    @Synchronized
    private fun updateForeground(active: List<DownloadTask>, force: Boolean = false) {
        // 通知刷新节流:500ms 内只更新一次,避免高频进度打爆系统通知
        val now = System.currentTimeMillis()
        if (!force && now - lastNotifAt < 500) return
        lastNotifAt = now
        val current = active.firstOrNull { it.status == TaskStatus.DOWNLOADING || it.status == TaskStatus.PROCESSING }
            ?: active.first()

        val title = if (current.status == TaskStatus.PROCESSING) "正在合并/转码…"
        else "正在下载 · ${active.size} 个任务"

        val builder = NotificationCompat.Builder(this, SuApp.CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent())

        // Android requires a foreground notification even when progress details are off.
        progressDetails(current, showProgress)?.let { details ->
            builder.setContentText(details.name)
                .setProgress(100, details.percent, current.status == TaskStatus.PROCESSING)
                .setSubText(details.speedLabel)
        }
        if (current.status == TaskStatus.DOWNLOADING) {
            builder.addAction(0, "暂停", servicePending(ACTION_PAUSE_TASK, current.taskId))
        }
        builder.addAction(0, "取消", servicePending(ACTION_CANCEL_TASK, current.taskId))

        startAsForeground(builder.build())
    }

    @Synchronized
    private fun startAsForeground(notification: Notification) {
        if (destroyed) return
        holdCpuWhileWorking()
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (denied: IllegalStateException) {
            // A dataSync start can be accepted but promotion denied after the budget expires.
            if (Build.VERSION.SDK_INT < 31 || denied !is android.app.ForegroundServiceStartNotAllowedException) throw denied
            Log.w("DownloadService", "Foreground promotion denied", denied)
            pauseAndStop(latestStartId, "系统限制了后台下载")
        }
    }

    @SuppressLint("WakelockTimeout")
    @Synchronized
    private fun holdCpuWhileWorking() {
        if (destroyed) return
        val current = wakeLock
        if (current?.isHeld == true) return
        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:parse-download")
            .apply {
                setReferenceCounted(false)
                acquire()
            }
    }

    private fun notifyDone(task: DownloadTask) {
        val success = task.status == TaskStatus.COMPLETED
        val primary = task.outputFiles.firstOrNull()
        val ref = primary?.takeIf { it.startsWith("content://") } ?: task.resultPath.ifBlank { primary.orEmpty() }
        val published = ref.takeIf { it.startsWith("content://") }?.let { android.net.Uri.parse(it) }
        val resultFile = ref.takeIf { published == null && it.isNotBlank() }?.let(::File)
        val openIntent = if (success && (published != null || resultFile?.isFile == true)) {
            runCatching {
                val uri = published ?: FileProvider.getUriForFile(
                    this, "$packageName.fileprovider", requireNotNull(resultFile),
                )
                PendingIntent.getActivity(
                    this, task.taskId.hashCode(),
                    Intent(Intent.ACTION_VIEW).apply {
                        val mime = runCatching { contentResolver.getType(uri) }.getOrNull()
                        setDataAndType(uri, mime ?: mimeTypeOf(task.resultPath.ifBlank { ref }))
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }.getOrNull()
        } else null

        val builder = NotificationCompat.Builder(this, SuApp.CHANNEL_DONE)
            .setSmallIcon(if (success) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(if (success) "下载完成" else if (task.status == TaskStatus.FAILED) "下载失败" else "任务已取消")
            .setContentText(
                if (success && task.mediaKind.isGallery) {
                    "${task.title}（${task.resultFileCount} 个文件）"
                } else if (success) "${task.title}(${Formatter.humanBytes(task.totalBytes)})"
                else task.error.ifBlank { task.title },
            )
            .setAutoCancel(true)
            .setContentIntent(contentIntent())

        if (openIntent != null) builder.addAction(0, "打开", openIntent)

        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        manager.notify(doneNotificationId++, builder.build())
    }

    private fun mimeTypeOf(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "mp4", "m4a" -> "video/mp4"
        "mkv", "webm" -> "video/x-matroska"
        "mp3" -> "audio/mpeg"
        "flac" -> "audio/flac"
        "srt" -> "application/x-subrip"
        else -> "application/octet-stream"
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        pauseAndStop(startId, "已达到系统后台下载时限")
    }

    @Synchronized
    private fun pauseAndStop(startId: Int, title: String) {
        if (destroyed) return
        destroyed = true
        serviceRunning = false
        scope.cancel()
        handleServiceTimeout(
            pause = { SuApp.queueManager.pauseAll(includeProcessing = true, systemRestriction = true) },
            schedulePersistence = {
                persistQueue()
            },
            notifyUser = {
                val notification = NotificationCompat.Builder(this, SuApp.CHANNEL_DONE)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(title)
                    .setContentText("下载任务已安全暂停，打开应用即可继续。")
                    .setContentIntent(contentIntent())
                    .setAutoCancel(true)
                    .build()
                getSystemService(android.app.NotificationManager::class.java)?.notify(1899, notification)
            },
            removeForeground = { stopForeground(STOP_FOREGROUND_REMOVE) },
            releaseLock = ::releaseWakeLock,
            stop = { stopSelf(startId) },
        )
    }

    private fun persistQueue() {
        SuApp.instance.appScope.launch {
            withContext(NonCancellable) {
                runCatching { SuApp.queueManager.persistNow() }
                    .onFailure { Log.e("DownloadService", "Could not persist pending downloads", it) }
            }
        }
    }

    override fun onDestroy() {
        destroyed = true
        serviceRunning = false
        scope.cancel()
        releaseWakeLock()
        // 周期快照之外再做一次 best-effort 保存；使用应用作用域，避免被本服务 scope.cancel() 一并取消。
        persistQueue()
        super.onDestroy()
    }

    @Synchronized
    private fun releaseWakeLock() {
        wakeLock?.let { lock -> if (lock.isHeld) lock.release() }
        wakeLock = null
    }

    companion object {
        private const val DEFAULT_PARSE_TOKEN = "default"
        private val parseSessions = ParseSessionTracker()
        private val shareParseNotifSequence = AtomicInteger(0)
        private val parsingState = MutableStateFlow(ParsingState())
        @Volatile private var serviceRunning = false

        const val NOTIF_ID = 1
        const val ACTION_PAUSE_ALL = "com.su.downloader.action.PAUSE_ALL"
        const val ACTION_PAUSE_TASK = "com.su.downloader.action.PAUSE_TASK"
        const val ACTION_CANCEL_TASK = "com.su.downloader.action.CANCEL_TASK"
        private const val ACTION_PARSE_BEGIN = "com.su.downloader.action.PARSE_BEGIN"
        const val EXTRA_TASK_ID = "task_id"
        private const val EXTRA_AUTO_DOWNLOAD = "auto_download"
        private const val PARSE_RESULT_NOTIF_ID = 1900

        internal fun shouldStayForeground(hasActiveWork: Boolean, parsingActive: Boolean): Boolean =
            hasActiveWork || parsingActive

        fun start(context: Context) {
            startService(context, Intent(context, DownloadService::class.java))
        }

        fun notifyNetworkRecovered(context: Context) {
            // One replaceable notification for all waiting jobs. Tapping brings the app to the foreground.
            runCatching {
                val open = Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                val notification = NotificationCompat.Builder(context, SuApp.CHANNEL_DONE)
                    .setSmallIcon(android.R.drawable.stat_sys_download)
                    .setContentTitle("网络已恢复，点击继续下载")
                    .setContentIntent(PendingIntent.getActivity(
                        context, 1898, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ))
                    .setOnlyAlertOnce(true)
                    .setAutoCancel(true)
                    .build()
                context.getSystemService(android.app.NotificationManager::class.java)?.notify(1898, notification)
            }.onFailure { Log.w("DownloadService", "Network recovery notification unavailable", it) }
        }

        /** 必须在用户点击解析、应用仍在前台时调用，规避 Android 12+ 后台启动限制。 */
        fun startParsing(context: Context, autoDownload: Boolean, token: String = DEFAULT_PARSE_TOKEN) {
            val state = parseSessions.begin(token, autoDownload)
            parsingState.value = state
            try {
                startService(
                    context,
                    Intent(context, DownloadService::class.java)
                        .setAction(ACTION_PARSE_BEGIN)
                        .putExtra(EXTRA_AUTO_DOWNLOAD, state.autoDownload),
                )
            } catch (error: Throwable) {
                parsingState.value = parseSessions.end(token)
                throw error
            }
        }

        fun finishParsing(token: String = DEFAULT_PARSE_TOKEN) {
            parsingState.value = parseSessions.end(token)
        }

        /** 解析结果使用独立通知，避免被前台服务通知移除时一起消失。 */
        fun notifyParsingResult(
            context: Context,
            success: Boolean,
            message: String,
            autoDownload: Boolean = false,
            isShare: Boolean = false,
            title: String = if (success) "解析成功" else "解析失败",
        ) {
            val appContext = context.applicationContext
            val notifId = if (isShare) 1901 + (shareParseNotifSequence.getAndIncrement() % 99) else PARSE_RESULT_NOTIF_ID
            val detail = when {
                success && autoDownload -> "$message\n已按默认设置开始下载"
                else -> message
            }.ifBlank { if (success) "视频信息已解析完成" else "请返回应用查看错误详情" }
            val notification = NotificationCompat.Builder(appContext, SuApp.CHANNEL_DONE)
                .setSmallIcon(
                    if (success) android.R.drawable.stat_sys_download_done
                    else android.R.drawable.stat_notify_error,
                )
                .setContentTitle(title)
                .setContentText(detail.lineSequence().firstOrNull().orEmpty())
                .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
                .setAutoCancel(true)
                .setOnlyAlertOnce(false)
                .setContentIntent(
                    PendingIntent.getActivity(
                        appContext,
                        notifId,
                        Intent(appContext, MainActivity::class.java).apply {
                            action = Intent.ACTION_MAIN
                            addCategory(Intent.CATEGORY_LAUNCHER)
                            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        },
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
                .build()
            val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as
                android.app.NotificationManager
            manager.notify(notifId, notification)
        }

        fun isRunning(): Boolean = serviceRunning

        private fun startService(context: Context, intent: Intent) {
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
