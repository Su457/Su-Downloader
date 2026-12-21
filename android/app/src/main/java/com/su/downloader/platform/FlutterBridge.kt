package com.su.downloader.platform

import android.app.Activity
import android.content.*
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import androidx.core.graphics.drawable.toBitmap
import com.su.downloader.SuApp
import com.su.downloader.data.CookieStore
import com.su.downloader.data.model.*
import com.su.downloader.engine.YdlEngine
import com.su.downloader.service.DownloadService
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.*
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.concurrent.atomic.AtomicLong

/** UI lifecycle owns subscriptions only; the application owns parsing, persistence and downloads. */
class FlutterBridge(private val activity: Activity, engine: FlutterEngine) : EventChannel.StreamHandler {
    private val app = SuApp.instance
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val channel = MethodChannel(engine.dartExecutor.binaryMessenger, "com.su.downloader/ui")
    private val events = EventChannel(engine.dartExecutor.binaryMessenger, "com.su.downloader/ui_events")
    private var sink: EventChannel.EventSink? = null
    private var subscription: Job? = null
    private var pendingProgress: Job? = null
    private var updatingEngine = false
    private var lastIdentity: Any? = null
    private val revision = AtomicLong()

    init {
        channel.setMethodCallHandler { call, result ->
            scope.launch {
                try { result.success(command(call)) }
                catch (e: CancellationException) { result.error("detached", "界面连接已关闭，请重试", null); throw e }
                catch (e: Exception) { result.error("operation_failed", e.message ?: "操作失败", null) }
            }
        }
        events.setStreamHandler(this)
        engine.platformViewsController.registry.registerViewFactory(
            "com.su.downloader/login", LoginViewFactory(engine.dartExecutor.binaryMessenger))
    }
    private fun snapshot(config: AppConfig = app.queueManager.config): Map<String, Any?> = mapOf(
        "revision" to revision.incrementAndGet(), "settings" to config.toUi(),
        "tasks" to app.queueManager.tasks.value.map { it.toUi() },
        "parse" to app.downloadActions.parsing.value.toUi(),
        "historyRevision" to app.historyDb.revisionFlow.value,
    )
    override fun onListen(arguments: Any?, eventSink: EventChannel.EventSink) {
        subscription?.cancel(); pendingProgress?.cancel(); sink = eventSink; lastIdentity = null
        subscription = scope.launch {
            combine(app.queueManager.tasks, app.configStore.config,
                app.downloadActions.parsing, app.historyDb.revisionFlow) { tasks, config, parse, history ->
                Triple(listOf(tasks.map { listOf(it.taskId, it.status, it.error, it.resultPath) }, config, parse, history), config, tasks)
            }.collect { (identity, config, _) ->
                if (identity != lastIdentity) {
                    lastIdentity = identity
                    pendingProgress?.cancel(); pendingProgress = null
                    sink?.success(snapshot(config))
                } else if (pendingProgress == null) {
                    pendingProgress = scope.launch {
                        delay(100)
                        sink?.success(snapshot(app.configStore.config.first()))
                        pendingProgress = null
                    }
                }
            }
        }
    }
    override fun onCancel(arguments: Any?) {
        subscription?.cancel(); subscription = null
        pendingProgress?.cancel(); pendingProgress = null; sink = null
    }
    fun dispose() {
        onCancel(null); channel.setMethodCallHandler(null); events.setStreamHandler(null); scope.cancel()
    }
    private suspend fun command(call: MethodCall): Any? {
        val args = call.arguments as? Map<*, *> ?: emptyMap<Any, Any>()
        fun text(key: String) = args[key]?.toString().orEmpty()
        return when (call.method) {
            "snapshot" -> snapshot(app.configStore.config.first())
            "syncLaunchTheme" -> {
                LaunchTheme.synchronize(activity, LaunchColors.fromArguments(args)); null
            }
            "parse" -> app.downloadActions.parse(
                text("url"),
                args["autoDownload"] == true,
                args["forceDouyinHd"] == true,
            ).let { null }
            "replaceUrl" -> app.downloadActions.replaceUrl(text("url")).let { null }
            "cancelParse" -> app.downloadActions.stop().let { null }
            "enqueue" -> app.downloadActions.enqueue(
                (args["options"] as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value }.orEmpty(),
                (args["generation"] as? Number)?.toLong() ?: -1)
            "pauseAll" -> app.queueManager.pauseAll().let { null }
            "taskAction" -> {
                val task = requireNotNull(app.queueManager.task(text("taskId"))) { "任务已移除" }
                val action = text("action")
                require(action in taskActions(task)) { "任务状态已变化，请重试" }
                when (action) {
                    "pause" -> app.queueManager.pause(task.taskId)
                    "resume" -> { app.queueManager.resume(task.taskId); DownloadService.start(activity) }
                    "cancel" -> app.queueManager.cancel(task.taskId)
                    "retry" -> { app.queueManager.retry(task.taskId); DownloadService.start(activity) }
                    "remove" -> app.queueManager.removeFromQueue(task.taskId)
                    "open" -> openPath(task.resultPath)
                    "folder" -> folder(task.resultPath)
                }; null
            }
            "history" -> withContext(Dispatchers.IO) { app.historyDb.query(text("query"), "all").map { it.toUi() } }
            "historyAction" -> {
                val id = (args["id"] as? Number)?.toLong() ?: error("记录 ID 无效")
                val record = requireNotNull(app.historyDb.recordById(id)) { "记录已更新或移除，请刷新后重试" }
                when (text("action")) {
                    "open" -> openPath(record.savePath)
                    "folder" -> folder(record.savePath)
                    "retry" -> app.downloadActions.retryHistory(record)
                    "delete" -> app.downloadActions.deleteHistory(record, args["withFiles"] == true)
                    else -> error("不支持的操作")
                }; null
            }
            "clearHistory" -> app.historyDb.clearFinished().let { null }
            "updateSettings" -> {
                updateSetting(app.configStore, text("key"), args["value"])
                if (text("key") == "usePublicStorage" && args["value"] == true &&
                    android.os.Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
                    activity.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:${activity.packageName}")))
                }; null
            }
            "clipboard" -> {
                val item = (activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .primaryClip?.getItemAt(0)
                if (args["linkOnly"] == true) {
                    item?.text?.toString()?.let(YdlEngine::extractMediaUrl)?.takeIf {
                        it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
                    }
                } else {
                    item?.coerceToText(activity)?.toString()
                }
            }
            "thumbnail" -> thumbnail(text("url"))
            "loginSites" -> withContext(Dispatchers.IO) {
                CookieStore.loginSites(activity).map { it.toUi() }
            }
            "clearSiteCookies" -> CookieStore.clear(activity, text("site"))
            "clearCookies" -> {
                require(args.isEmpty()) { "清除单个站点请使用站点管理入口" }
                check(CookieStore.clear(activity)) { "本机凭证已清除，内置浏览器可能仍保留登录状态" }
                null
            }
            "openOriginal" -> {
                val url = text("url")
                require(url == app.downloadActions.parsing.value.url && webHost(url) != null) { "作品链接无效或已更改" }
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
                null
            }
            "engineVersion" -> withContext(Dispatchers.IO) { YdlEngine.versionName(activity) }
            "updateEngine" -> {
                check(!updatingEngine) { "引擎正在更新，请稍候" }
                updatingEngine = true
                try { YdlEngine.awaitReady(); YdlEngine.update(activity, app.configStore.config.first()) ?: "已是最新版本" }
                finally { updatingEngine = false }
            }
            else -> error("不支持的命令：${call.method}")
        }
    }
    private fun openPath(path: String) {
        require(path.isNotBlank() && File(path).exists()) { "文件不存在或已被移动" }
        if (File(path).isDirectory) openFolderSafe(activity, path) else openFileSafe(activity, path)
    }
    private fun folder(path: String) {
        require(path.isNotBlank()) { "这条记录没有保存路径" }
        val target = File(path)
        val dir = if (target.isDirectory) target else target.parentFile
        require(dir != null && dir.exists()) { "所在文件夹不存在或已被移动" }
        openFolderSafe(activity, path)
    }
    private suspend fun thumbnail(url: String): String? = withContext(Dispatchers.IO) {
        require(Uri.parse(url).scheme in setOf("https", "http")) { "缩略图地址无效" }
        val cache = File(activity.cacheDir, "flutter-thumbnails").apply { mkdirs() }
        val key = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
        val target = File(cache, "$key.jpg")
        if (target.exists() && System.currentTimeMillis() - target.lastModified() < 7 * 86400000L) return@withContext target.absolutePath
        val result = activity.imageLoader.execute(ImageRequest.Builder(activity).data(url).size(640).allowHardware(false).build())
        if (result !is SuccessResult) return@withContext null
        val temp = File.createTempFile("thumb-", ".jpg", cache)
        try {
            temp.outputStream().use { result.drawable.toBitmap().compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }
            if (!temp.renameTo(target)) { temp.copyTo(target, overwrite = true); temp.delete() }
            cache.listFiles()?.sortedByDescending { it.lastModified() }?.drop(256)?.forEach { it.delete() }
            target.absolutePath
        } finally { temp.delete() }
    }
}
