package com.su.downloader.platform

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.ComponentName
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.core.content.FileProvider
import com.su.downloader.data.HistoryDb
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.HistoryRecord
import com.su.downloader.data.model.TaskStatus
import com.su.downloader.engine.StoragePublisher
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val SHARE_LIMIT = 18

internal fun HistoryRecord.mediaTask() = DownloadTask(
    taskId = taskId, url = url, title = title, site = site, status = status,
    outputDir = "", filename = "", resultPath = savePath,
    mediaKind = HistoryDb.mediaKindOf(optionsJson),
    downloadType = HistoryDb.downloadTypeOf(optionsJson),
    downloadBackend = HistoryDb.downloadBackendOf(optionsJson, site),
    outputFiles = outputFiles.ifEmpty { HistoryDb.outputFiles(optionsJson) },
)

/** A manifest is authoritative. Only older albums need a scan of generated names. */
private fun DownloadTask.mediaRefs(): List<String> {
    require(status == TaskStatus.COMPLETED) { "任务尚未完成" }
    val refs = outputFiles.ifEmpty {
        val path = File(resultPath)
        if ((mediaKind.isGallery || downloadBackend.isCollection) && path.isDirectory) {
            path.listFiles().orEmpty().filter { generatedItem.matches(it.name) && it.canonicalFile.parentFile == path.canonicalFile }
                .sortedBy { it.name }.map { it.absolutePath }
        } else listOf(resultPath)
    }
    return refs.distinct().filter {
        if (it.startsWith("content://")) contentExists(Uri.parse(it)) == true
        else File(it).let { file -> file.isAbsolute && file.isFile }
    }.also { require(it.isNotEmpty()) { "文件不存在或已被移动" } }
}

internal fun shareMime(types: List<String>): String {
    val first = types.first()
    if (types.all { it == first }) return first
    val family = first.substringBefore('/')
    return if (types.all { it.startsWith("$family/") }) "$family/*" else "*/*"
}

internal suspend fun shareMedia(context: Context, task: DownloadTask) {
    val (send, truncated) = withContext(Dispatchers.IO) {
        val refs = task.mediaRefs()
        val streams = ArrayList<Uri>()
        val types = refs.take(SHARE_LIMIT).map { ref ->
            val uri = if (ref.startsWith("content://")) Uri.parse(ref)
                else FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(ref))
            streams.add(uri)
            context.contentResolver.getType(uri)?.takeUnless { it == "application/octet-stream" }
                ?: mimeOf(if (ref.startsWith("content://") && refs.size == 1) task.resultPath.ifBlank { ref } else ref)
        }
        val multiple = streams.size > 1
        Intent(if (multiple) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND).apply {
            type = shareMime(types)
            if (multiple) putParcelableArrayListExtra(Intent.EXTRA_STREAM, streams)
            else putExtra(Intent.EXTRA_STREAM, streams.first())
            clipData = ClipData("分享媒体", types.distinct().toTypedArray(), ClipData.Item(streams.first())).apply {
                streams.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } to (refs.size > SHARE_LIMIT)
    }
    if (truncated) Toast.makeText(context, "本次仅分享前 ${SHARE_LIMIT} 个文件", Toast.LENGTH_SHORT).show()
    context.startActivity(Intent.createChooser(send, "分享媒体"))
}

internal suspend fun saveToGallery(context: Context, task: DownloadTask) {
    val count = withContext(Dispatchers.IO) {
        val root = (context.getExternalFilesDir(null) ?: context.filesDir).canonicalFile
        val files = task.mediaRefs().map { File(it).canonicalFile }
        require(files.all { it.path.startsWith(root.path + File.separator) && it.isFile }) {
            "仅支持导出应用专属目录中的文件"
        }
        val album = if (task.downloadBackend.isCollection || task.mediaKind.isGallery)
            files.first().parentFile?.name.orEmpty() else ""
        StoragePublisher(context).publish(
            task.copy(storageMode = "public", conflictAction = "rename"), files, album,
        ).size
    }
    Toast.makeText(context, "已存入公共媒体目录（$count 个文件），原文件已保留", Toast.LENGTH_SHORT).show()
}

fun openFolderSafe(context: android.content.Context, filePath: String) {
    if (filePath.startsWith("content://")) {
        return openFileSafe(context, filePath, DocumentsContract.Document.MIME_TYPE_DIR)
    }
    val file = java.io.File(filePath)
    val dir = if (file.isDirectory) file else file.parentFile
    if (dir == null || !dir.exists()) {
        openFileSafe(context, filePath)
        return
    }
    val sdcard = android.os.Environment.getExternalStorageDirectory().absolutePath
    val path = dir.absolutePath
    if (path.startsWith(sdcard)) {
        val vivoFileManagerIntent = Intent("com.android.filemanager.FILE_OPEN").apply {
            component = ComponentName(
                "com.android.filemanager",
                "com.android.filemanager.FileManagerListActivity",
            )
            putExtra("OutsideOpenDir", true)
            putExtra("FilePathToBeOpenAfterScan", path)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(vivoFileManagerIntent) }.isSuccess) return

        val docId = "primary:" + path
            .removePrefix(sdcard)
            .removePrefix("/")

        val uri = DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents",
            docId
        )

        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(
                uri,
                "vnd.android.document/directory"
            )
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        val pm = context.packageManager

        val activities = pm.queryIntentActivities(
            intent,
            0
        )

        if (activities.isNotEmpty()) {
            // 优先打开支持目录浏览的文件管理器
            context.startActivity(intent)
            return
        }
    }
    runCatching {
        context.startActivity(
            android.content.Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return
    }
    openFileSafe(context, filePath)
}

/** 常见媒体扩展名 → MIME,用于"打开文件" */
fun mimeOf(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
    "mp4", "m4v" -> "video/mp4"
    "mkv" -> "video/x-matroska"
    "webm" -> "video/webm"
    "m4a" -> "audio/mp4"
    "gif" -> "image/gif"
    "mp3" -> "audio/mpeg"
    "flac" -> "audio/flac"
    "opus" -> "audio/opus"
    "srt" -> "application/x-subrip"
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "webp" -> "image/webp"
    else -> "application/octet-stream"
}

/**
 * 打开已下载文件,三级兜底保证一定有响应:
 * 播放器(ACTION_VIEW)→ 系统分享面板(ACTION_SEND)→ Toast 提示。
 */
fun openFileSafe(context: android.content.Context, path: String, fallbackMime: String = mimeOf(path)) {
    if (path.startsWith("content://")) {
        val uri = android.net.Uri.parse(path)
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull() ?: fallbackMime
        return openUriSafe(context, uri, mime)
    }
    val file = java.io.File(path)
    if (path.isBlank() || !file.exists()) {
        android.widget.Toast.makeText(context, "文件不存在或已被移动", android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    val uri = runCatching {
        androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull()
    if (uri == null) {
        android.widget.Toast.makeText(context, "无法访问该文件", android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    openUriSafe(context, uri, fallbackMime)
}

internal fun openUriSafe(context: android.content.Context, uri: android.net.Uri, mime: String) {
    val view = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mime)
        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(view)
        return
    } catch (_: Exception) {
    }
    val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
        type = mime
        putExtra(android.content.Intent.EXTRA_STREAM, uri)
        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(android.content.Intent.createChooser(share, "选择应用打开").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        android.widget.Toast.makeText(context, "未找到可打开该文件的应用", android.widget.Toast.LENGTH_SHORT).show()
    }
}

