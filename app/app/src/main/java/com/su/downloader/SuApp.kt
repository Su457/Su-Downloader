package com.su.downloader

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.util.Log
import com.su.downloader.data.ConfigStore
import com.su.downloader.data.HistoryDb
import com.su.downloader.data.PendingTasks
import com.su.downloader.engine.QueueManager
import com.su.downloader.engine.YdlEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class SuApp : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var configStore: ConfigStore
        private set
    lateinit var historyDb: HistoryDb
        private set
    lateinit var queueManager: QueueManager
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        configStore = ConfigStore(this)
        historyDb = HistoryDb(this)
        queueManager = QueueManager(this, configStore, historyDb)
        createNotificationChannels()

        appScope.launch(Dispatchers.IO) {
            // 旧版按站点分文件的 Cookie 迁移到共享 cookies.txt
            runCatching { com.su.downloader.data.CookieStore.migrateLegacy(this@SuApp) }
            val engineOk = runCatching { YdlEngine.init(this@SuApp) }
                .onFailure { Log.e(TAG, "engine init failed", it) }
                .isSuccess
            if (engineOk) {
                // 恢复上次退出时未完成的任务(与桌面版一致)
                val restored = PendingTasks.restore(this@SuApp)
                restored.forEach { queueManager.addTask(it) }
                // 启动时静默升级 yt-dlp:修复各站点解析变化(可在设置关闭)
                val autoUpdate = runCatching {
                    configStore.config.first().autoUpdateYtdlp
                }.getOrDefault(true)
                if (autoUpdate) {
                    runCatching {
                        com.yausername.youtubedl_android.YoutubeDL.getInstance()
                            .updateYoutubeDL(this@SuApp, com.yausername.youtubedl_android.YoutubeDL.UpdateChannel.STABLE)
                    }.onFailure { Log.w(TAG, "yt-dlp auto update failed: ${it.message}") }
                }
            }
        }
    }

    private fun createNotificationChannels() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PROGRESS, "下载进度", NotificationManager.IMPORTANCE_LOW,
            ).apply { description = "后台下载的常驻进度通知" },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_DONE, "下载完成", NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = "任务完成或失败的提醒" },
        )
    }

    companion object {
        private const val TAG = "SuApp"
        const val CHANNEL_PROGRESS = "su_download_progress"
        const val CHANNEL_DONE = "su_download_done"

        /** 桌面版浏览器 UA:登录页完整渲染 + 图床正常加载 */
        const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

        lateinit var instance: SuApp
            private set

        val configStore get() = instance.configStore
        val historyDb get() = instance.historyDb
        val queueManager get() = instance.queueManager
    }
}
