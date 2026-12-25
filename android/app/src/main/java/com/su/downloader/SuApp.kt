package com.su.downloader

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.su.downloader.data.ConfigStore
import com.su.downloader.data.HistoryDb
import com.su.downloader.data.PendingTasks
import com.su.downloader.engine.ProxyPolicy
import com.su.downloader.engine.NetworkMonitor
import com.su.downloader.engine.QueueManager
import com.su.downloader.engine.WebViewProxyPolicy
import com.su.downloader.engine.YdlEngine
import com.su.downloader.platform.BatchParseCoordinator
import com.su.downloader.platform.AppUpdater
import com.su.downloader.service.DownloadService
import io.flutter.embedding.engine.FlutterEngineGroup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

class SuApp : Application(), ImageLoaderFactory {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var configStore: ConfigStore
        private set
    lateinit var historyDb: HistoryDb
        private set
    lateinit var queueManager: QueueManager
        private set
    val networkMonitor by lazy { NetworkMonitor(this) }

    val downloadActions by lazy { com.su.downloader.platform.DownloadActions(this) }
    internal val batchParseCoordinator by lazy { BatchParseCoordinator(this) }
    internal val appUpdater by lazy { AppUpdater(this) }
    val flutterEngineGroup: FlutterEngineGroup by lazy { FlutterEngineGroup(this) }

    override fun onCreate() {
        super.onCreate()
        instance = this
        configStore = ConfigStore(this)
        historyDb = HistoryDb(this)
        queueManager = QueueManager(this, configStore, historyDb, networkMonitor.state)
        createNotificationChannels()

        appScope.launch {
            configStore.config.collect { config ->
                ProxyPolicy.update(config)
                WebViewProxyPolicy.onConfigChanged(config)
            }
        }

        appScope.launch(Dispatchers.IO) {
            // 先迁移旧版明文凭证，再允许解析和恢复下载
            runCatching { com.su.downloader.data.CookieStore.migrateLegacy(this@SuApp) }
            // 必须先原子读取并批量导入，再允许空队列持久化；否则 Activity.onStop 会误删快照。
            val startupConfig = configStore.config.first()
            val restored = PendingTasks.restore(this@SuApp)
            queueManager.restorePending(restored, startupConfig)
            val engineOk = runCatching { YdlEngine.init(this@SuApp) }
                .onFailure { Log.e(TAG, "engine init failed", it) }
                .isSuccess
            if (engineOk) {
                // 启动时静默升级 yt-dlp:修复各站点解析变化(可在设置关闭)
                if (startupConfig.autoUpdateYtdlp) {
                    runCatching { YdlEngine.update(this@SuApp, startupConfig) }
                        .onFailure { Log.w(TAG, "yt-dlp auto update failed: ${it.message}") }
                }
                YdlEngine.markOperationalReady()
                if (queueManager.hasActiveWork) {
                    try {
                        DownloadService.start(this@SuApp)
                    } catch (denied: IllegalStateException) {
                        // Includes ForegroundServiceStartNotAllowedException on API 31+.
                        Log.w(TAG, "Background service start denied, pausing restored tasks", denied)
                        queueManager.pauseAll()
                        runCatching { queueManager.persistNow() }
                            .onFailure { Log.e(TAG, "Could not persist paused downloads", it) }
                    }
                }
                queueManager.enableScheduling()
            }
        }
    }

    /** Coil 的所有在线封面使用同一动态分流器；国内 CDN 始终显式直连。 */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient {
            OkHttpClient.Builder()
                .proxySelector(ProxyPolicy.imageProxySelector())
                .build()
        }
        .build()

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PROGRESS, "下载进度", NotificationManager.IMPORTANCE_LOW,
            ).apply { description = "后台下载的常驻进度通知" },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_DONE, "任务结果", NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = "解析、下载完成或失败的提醒" },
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
