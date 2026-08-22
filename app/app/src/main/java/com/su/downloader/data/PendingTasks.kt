package com.su.downloader.data

import android.content.Context
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.DownloadType
import com.su.downloader.data.model.TaskStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 未完成任务持久化,字段与桌面版 PERSISTENT_TASK_FIELDS 对齐,
 * 文件 pending_tasks.json,退出保存、启动恢复。
 */
object PendingTasks {

    private fun file(context: Context): File = File(context.filesDir, "pending_tasks.json")

    suspend fun save(context: Context, tasks: List<DownloadTask>) = withContext(Dispatchers.IO) {
        val running = tasks.filter { it.status in TaskStatus.RUNNING && it.status != TaskStatus.CANCELLING }
        val f = file(context)
        if (running.isEmpty()) {
            f.delete()
            return@withContext
        }
        val array = JSONArray()
        for (t in running) {
            array.put(JSONObject().apply {
                put("url", t.url)
                put("title", t.title)
                put("output_dir", t.outputDir)
                put("filename", t.filename)
                put("download_type", t.downloadType.name)
                put("quality", t.quality)
                put("file_format", t.fileFormat)
                put("subtitle_languages", JSONArray(t.subtitleLanguages))
                put("site", t.site)
                put("thumbnail", t.thumbnail)
                put("conflict_action", t.conflictAction)
            })
        }
        f.writeText(array.toString())
    }

    suspend fun restore(context: Context): List<DownloadTask> = withContext(Dispatchers.IO) {
        val f = file(context)
        if (!f.exists()) return@withContext emptyList()
        val restored = mutableListOf<DownloadTask>()
        runCatching {
            val array = JSONArray(f.readText())
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                val url = o.optString("url")
                val title = o.optString("title")
                val outputDir = o.optString("output_dir")
                val filename = o.optString("filename")
                if (url.isBlank() || title.isBlank() || outputDir.isBlank() || filename.isBlank()) continue
                val langs = mutableListOf<String>()
                val langArray = o.optJSONArray("subtitle_languages")
                if (langArray != null) for (j in 0 until langArray.length()) langs += langArray.optString(j)
                restored += DownloadTask(
                    url = url,
                    title = title,
                    outputDir = outputDir,
                    filename = filename,
                    downloadType = DownloadType.from(o.optString("download_type")),
                    quality = o.optString("quality").ifBlank { "best" },
                    fileFormat = o.optString("file_format").ifBlank { "mp4" },
                    subtitleLanguages = langs.ifEmpty { listOf("zh-Hans", "en") },
                    site = o.optString("site").ifBlank { "Other" },
                    thumbnail = o.optString("thumbnail"),
                    conflictAction = o.optString("conflict_action").ifBlank { "rename" },
                )
            }
        }
        f.delete()
        restored
    }
}
