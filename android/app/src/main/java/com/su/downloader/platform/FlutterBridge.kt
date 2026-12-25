package com.su.downloader.platform

import android.app.Activity
import android.content.*
import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.su.downloader.MainActivity
import com.su.downloader.data.ConfigStore
import com.su.downloader.data.HistoryDb
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import com.su.downloader.SuApp
import com.su.downloader.data.CookieStore
import com.su.downloader.data.model.*
import com.su.downloader.engine.YdlEngine
import com.su.downloader.service.DownloadService
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.*
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.concurrent.atomic.AtomicLong

internal fun batchOptions(raw: Any?): Map<String, Any?> {
    if (raw == null) return emptyMap()
    require(raw is Map<*, *>) { "无效的批量下载选项" }
    return raw.entries.associate { (key, value) ->
        require(key is String && value is String && value.isNotBlank()) { "无效的批量下载选项" }
        val valid = when (key) {
            "contentType" -> value in setOf("VIDEO", "VIDEO_SUBS", "AUDIO", "MP3")
            "quality" -> value in setOf("best", "2160", "1440", "1080", "720", "480")
            "format" -> value in setOf("mp4", "mkv", "webm", "mp3", "flac")
            "directory" -> '\u0000' !in value && value.split('/', '\\').none { it.trim() == ".." }
            else -> false
        }
        require(valid) { "无效的批量下载选项" }
        key to value
    }
}

/** UI lifecycle owns subscriptions only; the application owns parsing, persistence and downloads. */
class FlutterBridge internal constructor(
    private val activity: Activity,
    engine: FlutterEngine,
    private val share: ShareSession?,
) : EventChannel.StreamHandler {
    constructor(activity: Activity, engine: FlutterEngine) : this(activity, engine, null)

    private val app = SuApp.instance
    private val privateRoot = (app.getExternalFilesDir(null) ?: app.filesDir).absolutePath
    private val actions: DownloadActions get() = share?.actions ?: app.downloadActions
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
    private fun snapshot(config: AppConfig = app.queueManager.config): Map<String, Any?> = buildMap {
        put("revision", revision.incrementAndGet())
        put("settings", config.toUi())
        val network = app.networkMonitor.state.value
        put("network", mapOf(
            "connected" to network.connected, "wifi" to network.wifi, "metered" to network.metered,
        ))
        put("tasks", app.queueManager.tasks.value.map { it.toUi(privateRoot) })
        put("parse", actions.parsing.value.toUi())
        put("batch", app.batchParseCoordinator.state.value.toUi())
        put("appUpdate", app.appUpdater.state.value.toUi())
        put("historyRevision", app.historyDb.revisionFlow.value)
        if (share != null) put("share", share.snapshot(config))
    }
    override fun onListen(arguments: Any?, eventSink: EventChannel.EventSink) {
        subscription?.cancel(); pendingProgress?.cancel(); sink = eventSink; lastIdentity = null
        subscription = scope.launch {
            combine(app.queueManager.tasks, app.configStore.config,
                actions.parsing, app.historyDb.revisionFlow,
                combine(app.batchParseCoordinator.state, app.appUpdater.state, app.networkMonitor.state) { batch, update, network ->
                    Triple(batch, update, network)
                },
            ) { tasks, config, parse, history, operations ->
                Pair(
                    listOf(
                        tasks.map { listOf(it.taskId, it.status, it.error, it.resultPath) },
                        config,
                        parse,
                        operations,
                        history,
                        share?.snapshot(config),
                    ),
                    config,
                )
            }.collect { (identity, config) ->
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
    private var directoryRequest: CompletableDeferred<Uri?>? = null
    private var backupRequest: Pair<Int, CompletableDeferred<Uri?>>? = null
    private var permissionRequest: CompletableDeferred<Boolean>? = null
    private var notificationRequest: CompletableDeferred<Boolean>? = null

    fun onDocumentResult(request: Int, result: Int, data: Intent?): Boolean {
        val pending = when (request) {
            701 -> directoryRequest
            704, 705 -> backupRequest?.takeIf { it.first == request }?.second
            else -> return false
        }
        pending?.complete(if (result == Activity.RESULT_OK) data?.data else null)
        return true
    }

    private suspend fun backup(export: Boolean): Map<String, Any>? {
        check(activity is MainActivity) { "请从主界面的设置中操作" }
        check(backupRequest == null) { "请等待当前备份操作完成" }
        val code = if (export) 704 else 705
        val intent = if (export) {
            val date = SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(Date())
            Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json")
                .putExtra(Intent.EXTRA_TITLE, "su-downloader-backup-$date.json")
        } else {
            Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain"))
        }
        val result = CompletableDeferred<Uri?>()
        backupRequest = code to result
        try {
            activity.startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE), code)
            val uri = result.await() ?: return null
            return withContext(Dispatchers.IO) {
                if (export) BackupManager.exportBackup(app, uri)
                else BackupManager.importBackup(app, uri).toMap()
            }
        } finally {
            backupRequest = null
        }
    }

    fun onStoragePermissionResult(request: Int, grants: IntArray): Boolean {
        if (request != 702) return false
        permissionRequest?.complete(grants.firstOrNull() == PackageManager.PERMISSION_GRANTED)
        return true
    }

    fun onNotificationPermissionResult(requestCode: Int, grantResults: IntArray): Boolean {
        if (requestCode != 703) return false
        val pending = notificationRequest
        notificationRequest = null
        pending?.complete(grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED)
        return true
    }

    private suspend fun pickCustomDirectory(): String? {
        if (activity !is MainActivity) return null
        check(directoryRequest == null) { "请先完成目录选择" }
        val result = CompletableDeferred<Uri?>()
        directoryRequest = result
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            activity.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                flags or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION), 701)
            val tree = result.await() ?: return null
            activity.contentResolver.takePersistableUriPermission(tree, flags)
            app.configStore.update {
                it[ConfigStore.Keys.customTreeUri] = tree.toString()
                it[ConfigStore.Keys.storageMode] = "custom"
                it[ConfigStore.Keys.usePublicStorage] = false
            }
            return tree.toString()
        } finally {
            directoryRequest = null
        }
    }

    private fun notificationsEnabled() = NotificationManagerCompat.from(app).areNotificationsEnabled()

    private fun promptNotifications(once: Boolean): CompletableDeferred<Boolean>? {
        if (Build.VERSION.SDK_INT < 33 || activity.isFinishing || activity.isDestroyed) return null
        notificationRequest?.let { return it }
        val prefs = app.getSharedPreferences("permissions", Context.MODE_PRIVATE)
        if (once && prefs.getBoolean("notificationsPrompted", false)) return null
        val pending = CompletableDeferred<Boolean>()
        notificationRequest = pending
        try {
            activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 703)
            prefs.edit().putBoolean("notificationsPrompted", true).apply()
        } catch (e: Exception) {
            notificationRequest = null
            throw e
        }
        return pending
    }

    private fun requestNotificationsOnce() {
        // Keep the share sheet and download actions independent of the permission result.
        if (share == null && !notificationsEnabled()) promptNotifications(once = true)
    }

    private suspend fun requestNotifications(openSettingsIfDenied: Boolean): Boolean {
        if (notificationsEnabled()) return true
        if (promptNotifications(once = false)?.await() == true) return true
        if (openSettingsIfDenied && !activity.isFinishing && !activity.isDestroyed) {
            openNotificationSettings()
        }
        return false
    }

    private fun openNotificationSettings() {
        if (Build.VERSION.SDK_INT >= 26) {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName)
            if (runCatching { activity.startActivity(intent) }.isSuccess) return
        }
        activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", app.packageName, null)))
    }

    private suspend fun ensureWriteAccess(mode: String = "") {
        if (Build.VERSION.SDK_INT >= 29) return
        if (mode.ifBlank { app.configStore.config.first().storageMode } != "public") return
        val write = Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (activity.checkSelfPermission(write) == PackageManager.PERMISSION_GRANTED) return
        val request = permissionRequest ?: CompletableDeferred<Boolean>().also {
            permissionRequest = it
            activity.requestPermissions(arrayOf(write), 702)
        }
        try {
            check(request.await()) { "未授予公共目录写入权限，可改用应用专属目录" }
        } finally {
            permissionRequest = null
        }
    }

    fun dispose() {
        notificationRequest?.cancel()
        onCancel(null); channel.setMethodCallHandler(null); events.setStreamHandler(null); scope.cancel()
    }
    private suspend fun command(call: MethodCall): Any? {
        val args = call.arguments as? Map<*, *> ?: emptyMap<Any, Any>()
        fun text(key: String) = args[key]?.toString().orEmpty()
        return when (call.method) {
            "snapshot" -> snapshot(app.configStore.config.first())
            "romKeepAliveGuide" -> RomKeepAlive.guide(activity)
            "openAppSettings" -> {
                RomKeepAlive.openSettings(activity, text("target").ifEmpty { "details" })
                null
            }
            "notificationStatus" -> notificationsEnabled()
            "requestNotifications" -> requestNotifications(args["openSettingsIfDenied"] == true)
            "openNotificationSettings" -> { openNotificationSettings(); null }
            "syncLaunchTheme" -> {
                LaunchTheme.synchronize(activity, LaunchColors.fromArguments(args)); null
            }
            "parse" -> {
                if (text("url").isNotBlank()) requestNotificationsOnce()
                if (args["autoDownload"] == true && share == null) ensureWriteAccess()
                if (share != null) {
                    require(args["autoDownload"] != true) { "分享页请通过确认按钮开始下载" }
                    share.preview(text("url"), args["forceDouyinHd"] == true)
                } else {
                    app.downloadActions.parse(
                        text("url"),
                        args["autoDownload"] == true,
                        args["forceDouyinHd"] == true,
                    )
                }
                null
            }
            "replaceUrl" -> {
                require(share == null) { "分享页不支持修改链接" }
                app.downloadActions.replaceUrl(text("url")).let { null }
            }
            "cancelParse" -> actions.stop().let { null }
            "extractLinks" -> extractManualLinks(text("text"))
            "batchDownload" -> {
                require(share == null) { "分享页请通过确认按钮开始下载" }
                val raw = args["urls"] as? List<*>
                require(raw != null && raw.size in 1..MAX_BATCH_URLS) { "请选择 1 至 $MAX_BATCH_URLS 条链接" }
                val urls = raw.map {
                    requireNotNull((it as? String)?.let(::publicHttpUrl)) { "请提供有效的公开 HTTP(S) 链接" }
                }
                val options = batchOptions(args["options"])
                requestNotificationsOnce()
                ensureWriteAccess()
                app.batchParseCoordinator.enqueueAll(urls, options)
            }
            "cancelBatch" -> app.batchParseCoordinator.cancel().let { null }
            "clearBatch" -> app.batchParseCoordinator.clear().let { null }
            "enqueue" -> {
                requestNotificationsOnce()
                ensureWriteAccess()
                val options = (args["options"] as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value }.orEmpty()
                val generation = (args["generation"] as? Number)?.toLong() ?: -1
                if (share != null) share.enqueue(options, generation)
                else app.downloadActions.enqueue(options, generation)
            }
            "shareDownload" -> {
                requestNotificationsOnce()
                ensureWriteAccess()
                requireNotNull(share) { "当前不是分享会话" }.download(text("url"))
            }
            "shareDownloadAll" -> {
                val session = requireNotNull(share) { "当前不是分享会话" }
                val urls = (args["urls"] as? List<*>)?.map {
                    requireNotNull(it as? String) { "分享链接无效" }
                }.orEmpty()
                requestNotificationsOnce()
                ensureWriteAccess()
                session.downloadAll(urls)
            }
            "closeShare" -> {
                requireNotNull(share) { "当前不是分享会话" }.close()
                activity.finish()
                null
            }
            "pauseAll" -> app.queueManager.pauseAll().let { null }
            "taskAction" -> {
                val task = requireNotNull(app.queueManager.task(text("taskId"))) { "任务已移除" }
                val action = text("action")
                require(action in taskActions(task, privateRoot)) { "任务状态已变化，请重试" }
                if (action in setOf("resume", "retry", "retryFailedItems")) {
                    requestNotificationsOnce()
                    ensureWriteAccess(task.storageMode)
                }
                when (action) {
                    "pause" -> app.queueManager.pause(task.taskId)
                    "resume" -> { app.queueManager.resume(task.taskId); DownloadService.start(activity) }
                    "cancel" -> app.queueManager.cancel(task.taskId)
                    "retry" -> { app.queueManager.retry(task.taskId); DownloadService.start(activity) }
                    "retryFailedItems" -> {
                        app.queueManager.retryFailedItems(task.taskId)
                        DownloadService.start(activity)
                    }
                    "reparse" -> {
                        require(share == null && !actions.parsing.value.parsing) { "请先完成当前解析" }
                        requestNotificationsOnce()
                        YdlEngine.invalidateParse(task)
                        actions.parse(task.url, autoDownload = false)
                    }
                    "share" -> shareMedia(activity, task)
                    "saveToGallery" -> {
                        ensureWriteAccess("public")
                        saveToGallery(activity, task)
                    }
                    "remove" -> app.queueManager.removeFromQueue(task.taskId)
                    "open" -> openPath(task.resultPath, task.outputFiles)
                    "folder" -> folder(task.resultPath.ifBlank { task.outputFiles.firstOrNull().orEmpty() },
                        task.outputFolderUri, task.downloadBackend.isCollection)
                }; null
            }
            "history" -> withContext(Dispatchers.IO) {
                app.historyDb.query(text("query"), "all").map { it.toUi(privateRoot = privateRoot) }
            }
            "historyAction" -> {
                val id = (args["id"] as? Number)?.toLong() ?: error("记录 ID 无效")
                val record = requireNotNull(app.historyDb.recordById(id)) { "记录已更新或移除，请刷新后重试" }
                when (text("action")) {
                    "share" -> shareMedia(activity, record.mediaTask())
                    "saveToGallery" -> {
                        ensureWriteAccess("public")
                        saveToGallery(activity, record.mediaTask())
                    }
                    "open" -> openPath(record.savePath, record.outputFiles)
                    "folder" -> folder(record.savePath.ifBlank { record.outputFiles.firstOrNull().orEmpty() },
                        HistoryDb.folderUri(record.optionsJson),
                        HistoryDb.mediaKindOf(record.optionsJson).isGallery)
                    "retry" -> {
                        requestNotificationsOnce()
                        ensureWriteAccess(app.queueManager.task(record.taskId)?.storageMode.orEmpty())
                        app.downloadActions.retryHistory(record)
                    }
                    "delete" -> app.downloadActions.deleteHistory(record, args["withFiles"] == true,
                        (args["confirmedFiles"] as? List<*>)?.filterIsInstance<String>())
                    else -> error("不支持的操作")
                }; null
            }
            "clearHistory" -> app.historyDb.clearFinished().let { null }
            "updateSettings" -> {
                if (text("key") in setOf("notifyOnComplete", "persistentProgress") && args["value"] == true) {
                    requestNotificationsOnce()
                }
                if ((text("key") == "storageMode" && text("value") == "public") ||
                    (text("key") == "usePublicStorage" && args["value"] == true)) ensureWriteAccess("public")
                updateSetting(app.configStore, text("key"), args["value"])
                null
            }
            "pickCustomDirectory" -> pickCustomDirectory()
            "siblingInstall" -> withContext(Dispatchers.IO) { PackageMigration.inspect(app) }
            "exportBackup" -> backup(export = true)
            "importBackup" -> backup(export = false)
            "storageStats" -> app.queueManager.storageStats()
            "exportPrivateDownloads" -> {
                ensureWriteAccess("public")
                app.queueManager.exportPrivateDownloads()
            }
            "cleanTempFiles" -> mapOf("bytes" to app.queueManager.cleanTempFiles())
            "exportDiagnostics" -> {
                val report = withContext(Dispatchers.IO) {
                    DiagnosticReport.build(app, app.configStore.config.first())
                }
                val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Su Downloader 诊断信息", report))
                true
            }
            "clipboard" -> {
                if (args["linkOnly"] == true && !app.configStore.config.first().clipboardAutoDetect) return null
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
                require(url == actions.parsing.value.url && webHost(url) != null) { "作品链接无效或已更改" }
                activity.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
                null
            }
            "checkAppUpdate" -> {
                app.appUpdater.checkForUpdate(args["channel"] as? String)
                null
            }
            "downloadAppUpdate" -> { app.appUpdater.downloadUpdate(); null }
            "cancelAppUpdate" -> { app.appUpdater.cancelDownload(); null }
            "installAppUpdate" -> app.appUpdater.installUpdate(activity)
            "openExternalUrl" -> {
                val url = text("url")
                require(isProjectUrl(url)) { "仅支持打开本项目的 GitHub 链接" }
                activity.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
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
    private fun openPath(path: String, outputs: List<String>) {
        val ref = outputs.firstOrNull { it.startsWith("content://") || File(it).isFile }
            ?: path.ifBlank { outputs.firstOrNull().orEmpty() }
        if (ref.startsWith("content://")) return openFileSafe(activity, ref, mimeOf(path))
        require(ref.isNotBlank() && File(ref).exists()) { "文件不存在或已被移动" }
        if (File(ref).isDirectory) openFolderSafe(activity, ref) else openFileSafe(activity, ref)
    }
    private fun folder(path: String, folderUri: String, collection: Boolean) {
        if (folderUri.isNotBlank()) {
            activity.startActivity(Intent(Intent.ACTION_VIEW)
                .setDataAndType(Uri.parse(folderUri), android.provider.DocumentsContract.Document.MIME_TYPE_DIR)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            return
        }
        if (path.startsWith("content://")) return openFolderSafe(activity, path)
        if (Build.VERSION.SDK_INT >= 29 && path.startsWith(android.os.Environment.getExternalStorageDirectory().path + "/") &&
            !File(path).exists()) {
            val dir = if (collection) path else path.substringBeforeLast('/')
            val relative = dir.removePrefix(android.os.Environment.getExternalStorageDirectory().path + "/")
            val uri = android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$relative")
            activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, android.provider.DocumentsContract.Document.MIME_TYPE_DIR))
            return
        }
        require(path.isNotBlank()) { "这条记录没有保存路径" }
        val target = File(path)
        val dir = if (target.isDirectory) target else target.parentFile
        require(dir != null && dir.exists()) { "所在文件夹不存在或已被移动" }
        openFolderSafe(activity, path)
    }
    private suspend fun thumbnail(url: String): String? = withContext(Dispatchers.IO) {
        require(url.toUri().scheme in setOf("https", "http")) { "缩略图地址无效" }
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
