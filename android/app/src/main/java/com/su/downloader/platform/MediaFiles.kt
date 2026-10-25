package com.su.downloader.platform

import android.content.Intent
import android.content.ComponentName
import android.provider.DocumentsContract

fun openFolderSafe(context: android.content.Context, filePath: String) {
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
    "jpg", "jpeg", "png", "webp" -> "image/*"
    else -> "application/octet-stream"
}

/**
 * 打开已下载文件,三级兜底保证一定有响应:
 * 播放器(ACTION_VIEW)→ 系统分享面板(ACTION_SEND)→ Toast 提示。
 */
fun openFileSafe(context: android.content.Context, path: String) {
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
    val mime = mimeOf(path)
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

