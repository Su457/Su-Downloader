package com.su.downloader.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * 前台服务:队列有活动任务时挂常驻进度通知(暂停/取消动作),
 * 任务完成/失败时发独立提醒通知(可打开文件)。
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lastStatuses = mutableMapOf<String, String>()
    private var doneNotificationId = 2000
    private var observing = false
    private var lastNotifAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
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
                launch { watchIdle() }
            }
        }
        return START_STICKY
    }

    private suspend fun observeQueue() {
        SuApp.queueManager.tasks.collect { tasks ->
            val active = tasks.filter { it.status in setOf(TaskStatus.QUEUED, TaskStatus.STARTING, TaskStatus.DOWNLOADING, TaskStatus.PROCESSING, TaskStatus.CANCELLING) }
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

            if (active.isEmpty()) return@collect
            updateForeground(active, tasks)
        }
    }

    private suspend fun watchIdle() {
        // 队列空闲(全部终态或暂停)时停止前台服务
        while (scope.isActive) {
            delay(1500)
            if (!SuApp.queueManager.hasActiveWork) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return
            }
        }
    }

    private fun contentIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun servicePending(action: String, taskId: String? = null): PendingIntent =
        PendingIntent.getService(
            this, (action + (taskId ?: "")).hashCode(),
            Intent(this, DownloadService::class.java).apply {
                this.action = action
                taskId?.let { putExtra(EXTRA_TASK_ID, it) }
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun updateForeground(active: List<DownloadTask>, all: List<DownloadTask>) {
        // 通知刷新节流:500ms 内只更新一次,避免高频进度打爆系统通知
        val now = System.currentTimeMillis()
        if (now - lastNotifAt < 500) return
        lastNotifAt = now
        val current = active.firstOrNull { it.status == TaskStatus.DOWNLOADING || it.status == TaskStatus.PROCESSING }
            ?: active.first()

        val title = if (current.status == TaskStatus.PROCESSING) "正在合并/转码…"
        else "正在下载 · ${active.size} 个任务"

        val progress = current.progress.toInt().coerceIn(0, 100)
        val builder = NotificationCompat.Builder(this, SuApp.CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(current.title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent())
            .setProgress(100, progress, current.status == TaskStatus.PROCESSING)

        if (current.status == TaskStatus.DOWNLOADING) {
            builder.setSubText("${Formatter.humanPercent(current.progress)} · ${Formatter.humanSpeed(current.speed)}")
            builder.addAction(0, "暂停", servicePending(ACTION_PAUSE_TASK, current.taskId))
        }
        builder.addAction(0, "取消", servicePending(ACTION_CANCEL_TASK, current.taskId))

        val notification = builder.build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun notifyDone(task: DownloadTask) {
        val success = task.status == TaskStatus.COMPLETED
        val openIntent = if (success && task.resultPath.isNotBlank()) {
            runCatching {
                val uri = FileProvider.getUriForFile(
                    this, "$packageName.fileprovider", File(task.resultPath),
                )
                PendingIntent.getActivity(
                    this, task.taskId.hashCode(),
                    Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, mimeTypeOf(task.resultPath))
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
                if (success) "${task.title}(${Formatter.humanBytes(task.totalBytes)})"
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

    override fun onDestroy() {
        // 周期快照之外再做一次 best-effort 保存；使用应用作用域，避免被本服务 scope.cancel() 一并取消。
        SuApp.instance.appScope.launch { SuApp.queueManager.persistNow() }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val NOTIF_ID = 1
        const val ACTION_PAUSE_ALL = "com.su.downloader.action.PAUSE_ALL"
        const val ACTION_PAUSE_TASK = "com.su.downloader.action.PAUSE_TASK"
        const val ACTION_CANCEL_TASK = "com.su.downloader.action.CANCEL_TASK"
        const val EXTRA_TASK_ID = "task_id"

        fun start(context: Context) {
            val intent = Intent(context, DownloadService::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
