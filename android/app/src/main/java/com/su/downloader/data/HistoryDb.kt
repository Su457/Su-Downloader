package com.su.downloader.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.su.downloader.data.model.DownloadBackend
import com.su.downloader.data.model.DownloadTask
import com.su.downloader.data.model.DownloadType
import com.su.downloader.data.model.MediaKind
import com.su.downloader.data.model.HistoryRecord
import com.su.downloader.data.model.TaskStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 历史记录库,建表语句与桌面版 database/database.py 完全一致。
 */
class HistoryDb(context: Context) : SQLiteOpenHelper(context, "history.db", null, 1) {

    private val revision = MutableStateFlow(0L)
    val revisionFlow = revision

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS downloads (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                task_id TEXT NOT NULL,
                title TEXT NOT NULL,
                url TEXT NOT NULL,
                save_path TEXT NOT NULL DEFAULT '',
                file_size INTEGER NOT NULL DEFAULT 0,
                download_time TEXT NOT NULL,
                status TEXT NOT NULL,
                site TEXT NOT NULL DEFAULT 'Other',
                thumbnail TEXT NOT NULL DEFAULT '',
                options_json TEXT NOT NULL DEFAULT '{}',
                error TEXT NOT NULL DEFAULT ''
            )"""
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_downloads_time ON downloads(download_time DESC)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_downloads_title ON downloads(title)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    private fun bump() {
        revision.value = revision.value + 1
    }

    private fun optionsJson(task: DownloadTask): String {
        val json = JSONObject()
        json.put("download_type", task.downloadType.name)
        json.put("quality", task.quality)
        json.put("file_format", task.fileFormat)
        json.put("gif_compression_enabled", task.gifCompressionEnabled)
        json.put("gif_target_bytes", task.gifTargetBytes)
        json.put("filename", task.filename)
        json.put("output_dir", task.outputDir)
        json.put("filename_allocated", task.filenameAllocated)
        json.put("subtitle_languages", org.json.JSONArray(task.subtitleLanguages))
        json.put("subtitle_download", task.subtitleDownload)
        json.put("subtitle_embed", task.subtitleEmbed)
        json.put("media_kind", task.mediaKind.name)
        json.put("download_backend", task.downloadBackend.name)
        json.put("gallery_selection", task.gallerySelection.name)
        json.put("image_count", task.imageCount)
        json.put("video_count", task.videoCount)
        json.put("motion_count", task.motionCount)
        json.put("gif_count", task.gifCount)
        if (task.twitterKeys.isNotEmpty()) json.put("twitter_keys", org.json.JSONArray(task.twitterKeys))
        json.put("result_file_count", task.resultFileCount)
        return json.toString()
    }

    suspend fun addRecord(task: DownloadTask, savePath: String, downloadTime: String) = withContext(Dispatchers.IO) {
        // 先删同 task_id,重试不产生重复历史(与桌面版一致)
        writableDatabase.delete("downloads", "task_id=?", arrayOf(task.taskId))
        val values = ContentValues().apply {
            put("task_id", task.taskId)
            put("title", task.title)
            put("url", task.url)
            put("save_path", savePath)
            put("file_size", task.totalBytes)
            put("download_time", downloadTime)
            put("status", task.status)
            put("site", task.site)
            put("thumbnail", task.thumbnail)
            put("options_json", optionsJson(task))
            put("error", task.error)
        }
        writableDatabase.insert("downloads", null, values)
        bump()
    }

    suspend fun deleteByTaskId(taskId: String) = withContext(Dispatchers.IO) {
        writableDatabase.delete("downloads", "task_id=?", arrayOf(taskId))
        bump()
    }

    suspend fun clearFinished() = withContext(Dispatchers.IO) {
        writableDatabase.delete(
            "downloads",
            "status IN (?, ?, ?)",
            arrayOf(TaskStatus.COMPLETED, TaskStatus.FAILED, TaskStatus.CANCELLED),
        )
        bump()
    }

    /** 与桌面版一致的搜索:title/url/save_path LIKE,倒序 500 条 */
    suspend fun query(search: String, filter: String): List<HistoryRecord> = withContext(Dispatchers.IO) {
        val selection = StringBuilder()
        val args = mutableListOf<String>()
        if (search.isNotBlank()) {
            selection.append("(title LIKE ? OR url LIKE ? OR save_path LIKE ?)")
            val like = "%$search%"
            args += like; args += like; args += like
        }
        when (filter) {
            "video" -> {
                if (selection.isNotEmpty()) selection.append(" AND ")
                selection.append("(options_json LIKE '%VIDEO%')")
            }
            "audio" -> {
                if (selection.isNotEmpty()) selection.append(" AND ")
                selection.append("(options_json LIKE '%AUDIO%' OR options_json LIKE '%MP3%')")
            }
            "completed" -> {
                if (selection.isNotEmpty()) selection.append(" AND ")
                selection.append("status='completed'")
            }
            "failed" -> {
                if (selection.isNotEmpty()) selection.append(" AND ")
                selection.append("status='failed'")
            }
        }
        val list = mutableListOf<HistoryRecord>()
        readableDatabase.query(
            "downloads", null,
            selection.toString().ifBlank { null },
            args.toTypedArray(),
            null, null, "id DESC", "500",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list += readRecord(cursor)
            }
        }
        list
    }

    suspend fun recordById(id: Long): HistoryRecord? = withContext(Dispatchers.IO) {
        readableDatabase.query("downloads", null, "id=?", arrayOf(id.toString()),
            null, null, null, "1").use { cursor ->
            if (cursor.moveToFirst()) readRecord(cursor) else null
        }
    }

    private fun readRecord(cursor: android.database.Cursor): HistoryRecord {
        return HistoryRecord(
            id = cursor.getLong(0),
            taskId = cursor.getString(1),
            title = cursor.getString(2),
            url = cursor.getString(3),
            savePath = cursor.getString(4),
            fileSize = cursor.getLong(5),
            downloadTime = cursor.getString(6),
            status = cursor.getString(7),
            site = cursor.getString(8),
            thumbnail = cursor.getString(9),
            optionsJson = cursor.getString(10),
            error = cursor.getString(11),
        )
    }

    companion object {
        /** 从 options_json 还原下载类型(历史页筛选徽标用) */
        fun downloadTypeOf(optionsJson: String): DownloadType {
            return runCatching {
                DownloadType.from(JSONObject(optionsJson).optString("download_type"))
            }.getOrDefault(DownloadType.VIDEO)
        }

        fun mediaKindOf(optionsJson: String): MediaKind = runCatching {
            MediaKind.from(JSONObject(optionsJson).optString("media_kind"))
        }.getOrDefault(MediaKind.VIDEO)

        fun downloadBackendOf(optionsJson: String, site: String): DownloadBackend = runCatching {
            val json = JSONObject(optionsJson)
            val kind = MediaKind.from(json.optString("media_kind"))
            DownloadBackend.from(json.optString("download_backend"), site, kind)
        }.getOrDefault(DownloadBackend.YTDLP)
    }
}
